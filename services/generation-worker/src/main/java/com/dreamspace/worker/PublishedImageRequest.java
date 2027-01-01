package com.dreamspace.worker;

import com.dreamspace.shared.images.ImageAdapter;
import com.dreamspace.shared.images.ImageProfile;
import com.dreamspace.shared.images.ImagePayloadValidator;
import com.dreamspace.shared.images.QwenImageParameters;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import static com.dreamspace.worker.ImageProvider.*;

/** One pinned synchronous contract. No credentials, URLs or uploaded names enter the body. */
record PublishedImageRequest(String path,String contentType,BodyPublisher body) {
  static PublishedImageRequest build(ObjectMapper json,Endpoint endpoint,Request request) {
    var profile=ImageProfile.of(endpoint.adapter());
    boolean qwen=profile==ImageProfile.QWEN;
    String size=profile.size(request.aspectRatio(),request.resolution());
    profile.validateOutput(profile.options(),request.quality(),request.outputFormat());
    if (!endpoint.matchesProfile()
        || !size.equals(request.size()) || request.count()<1 || request.count()>4
        || profile.sequential() && request.count()!=1
        || request.referenceCount()>profile.references())
      throw new IllegalArgumentException("Invalid published image snapshot");
    int total=0;
    for (var ref:request.references()) {
      total+=ref.length();
      if (ref.length()>10_000_000 || total>profile.totalMb()*1_000_000)
        throw new IllegalArgumentException("Invalid reference length");
      var metadata=ImagePayloadValidator.validate(ref.bytes());
      if (!metadata.contentType().equals(ref.contentType())
          || profile.relay() && !List.of("image/png","image/jpeg").contains(ref.contentType())
          || qwen && !QwenImageParameters.validReference(ref.length(),metadata.width(),metadata.height()))
        throw new IllegalArgumentException("Invalid image reference");
    }
    if (profile.gemini()) return gemini(json,endpoint,request);
    var fields=new LinkedHashMap<String,Object>();
    fields.put("model",endpoint.modelId());
    fields.put("prompt",request.prompt());
    // The relay's single-image edit form documents only model, prompt and one binary image.
    // Its default is one result. The local sequence already dispatches one unit at a time.
    if(profile.sizedRelay() && (request.referenceCount()>0 && (!"自动".equals(request.aspectRatio())
        || profile.needsRatio(request.resolution())) || "auto".equals(size) && profile.needsRatio(request.resolution())))
      throw new IllegalArgumentException("Invalid relay size snapshot");
    if (request.referenceCount()==1 && (profile.sizedRelay() || ImageProfile.isZImageRelay(endpoint.adapter(),endpoint.modelId())))
      return edits(fields,request.references());
    if (!profile.relay() || !"auto".equals(size)) fields.put("size",size);
    fields.put("n",request.count());
    if (qwen) fields.put("response_format","url");
    else {
      if (request.quality()!=null) fields.put("quality",request.quality());
      if (!profile.relay()) fields.put("output_format",request.outputFormat());
      if (request.referenceCount()>0) return edits(fields,request.references());
    }
    String text;
    try { text=json.writeValueAsString(fields); }
    catch (com.fasterxml.jackson.core.JsonProcessingException failure) { throw new IllegalArgumentException("Invalid image request"); }
    var body=request.references().isEmpty()?BodyPublishers.ofString(text):inline(text,request.references());
    return new PublishedImageRequest("/images/generations","application/json",body);
  }

  private static PublishedImageRequest gemini(ObjectMapper json,Endpoint endpoint,Request request) {
    var parts=new ArrayList<BodyPublisher>();
    parts.add(BodyPublishers.ofString("{\"contents\":[{\"role\":\"user\",\"parts\":["));
    for (var ref:request.references()) {
      parts.add(BodyPublishers.ofString("{\"inlineData\":{\"mimeType\":\""+ref.contentType()+"\",\"data\":\""));
      parts.add(encoded(ref));
      parts.add(BodyPublishers.ofString("\"}},"));
    }
    try {
      var imageConfig=new LinkedHashMap<String,String>();
      imageConfig.put("imageSize",request.resolution());
      if (!"自动".equals(request.aspectRatio())) imageConfig.put("aspectRatio",request.aspectRatio());
      var config=java.util.Map.of("responseModalities",List.of("IMAGE"),"imageConfig",imageConfig);
      parts.add(BodyPublishers.ofString("{\"text\":"+json.writeValueAsString(request.prompt())
          +"}]}],\"generationConfig\":"+json.writeValueAsString(config)+"}"));
    } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
      throw new IllegalArgumentException("Invalid generation parameters");
    }
    var body=BodyPublishers.concat(parts.toArray(BodyPublisher[]::new));
    if (body.contentLength()<1 || body.contentLength()>20_000_000)
      throw new IllegalArgumentException("Request size out of bounds");
    return new PublishedImageRequest(ImageAdapter.geminiPath(endpoint.modelId()),"application/json",body);
  }

  private static BodyPublisher encoded(ReferenceImage ref) {
    // Keep a known content length and stream complete 3-byte groups.
    var base64=BodyPublishers.ofByteArrays(()->new Iterator<byte[]>() {
      private final java.nio.ByteBuffer source=ref.content();
      public boolean hasNext() { return source.hasRemaining(); }
      public byte[] next() {
        if (!hasNext()) throw new java.util.NoSuchElementException();
        byte[] chunk=new byte[Math.min(48*1024,source.remaining())];
        source.get(chunk);
        return Base64.getEncoder().encode(chunk);
      }
    });
    return BodyPublishers.fromPublisher(base64,4L*((ref.length()+2)/3));
  }

  private static BodyPublisher inline(String text,List<ReferenceImage> references) {
    boolean multiple=references.size()>1;
    List<BodyPublisher> parts=new ArrayList<>();
    parts.add(BodyPublishers.ofString(text.substring(0,text.length()-1)+",\"image\":"+(multiple?"[":"")));
    for (int i=0;i<references.size();i++) {
      var ref=references.get(i);
      parts.add(BodyPublishers.ofString((i==0?"":",")+"\"data:"+ref.contentType()+";base64,"));
      parts.add(encoded(ref));
      parts.add(BodyPublishers.ofString("\""));
    }
    parts.add(BodyPublishers.ofString(multiple?"]}":"}"));
    return BodyPublishers.concat(parts.toArray(BodyPublisher[]::new));
  }

  private static PublishedImageRequest edits(LinkedHashMap<String,Object> fields,List<ReferenceImage> references) {
    String boundary="ds-"+UUID.randomUUID().toString().replace("-","");
    String header="--"+boundary+"\r\nContent-Disposition: form-data; name=\"";
    var parts=new ArrayList<BodyPublisher>();
    fields.forEach((name,value)->parts.add(BodyPublishers.ofString(header+name+"\"\r\n\r\n"+value+"\r\n")));
    String name=references.size()>1?"image[]":"image";
    for (int i=0;i<references.size();i++) {
      var ref=references.get(i);
      String suffix=switch (ref.contentType()) { case "image/jpeg" -> ".jpg"; case "image/webp" -> ".webp"; default -> ".png"; };
      parts.add(BodyPublishers.ofString(header+name+"\"; filename=\"input-"+(i+1)+suffix
          +"\"\r\nContent-Type: "+ref.contentType()+"\r\n\r\n"));
      parts.add(ref.fileBody());
      parts.add(BodyPublishers.ofString("\r\n"));
    }
    parts.add(BodyPublishers.ofString("--"+boundary+"--\r\n"));
    return new PublishedImageRequest("/images/edits","multipart/form-data; boundary="+boundary,
        BodyPublishers.concat(parts.toArray(BodyPublisher[]::new)));
  }
}
