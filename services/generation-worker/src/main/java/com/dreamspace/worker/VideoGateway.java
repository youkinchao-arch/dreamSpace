package com.dreamspace.worker;

import com.dreamspace.shared.video.VideoProfile;
import com.dreamspace.shared.video.VideoMaterials;
import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.stereotype.Component;

/** Versioned gateway contracts. Never follow a redirect, send credentials to a result URL or replay a POST. */
@Component
final class VideoGateway {
  record Node(String base,String protocol,int timeoutMs,String key) {
    boolean vidu() { return VideoProfile.VIDU.equals(protocol); }
    VideoProfile profile() { return VideoProfile.protocol(protocol); }
    @Override public String toString() {return "VideoNode["+protocol+"]";}
  }
  record Request(String mode,String prompt,String ratio,String resolution,int seconds,String dataUri,String model,
                 List<VideoMaterials.Item> materials) {
    Request {materials=List.copyOf(materials);}
    Request(String mode,String prompt,String ratio,String resolution,int seconds,String dataUri,String model) {
      this(mode,prompt,ratio,resolution,seconds,dataUri,model,List.of());
    }
    Request(String mode,String prompt,String ratio,String resolution,int seconds,String dataUri) {
      this(mode,prompt,ratio,resolution,seconds,dataUri,null);
    }
    @Override public String toString() {return "VideoRequest["+mode+"]";}
  }
  enum Outcome { ACCEPTED, DECLINED, BUSY, UNKNOWN, RUNNING, FAILED, LOCATED, INVALID }
  record Reply(Outcome state,String id,String url,Instant expiresAt) {
    static Reply of(Outcome state) { return new Reply(state,null,null,null); }
    @Override public String toString() {return "VideoReply["+state+"]";}
  }
  private final ObjectMapper json;
  private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(12))
      .version(HttpClient.Version.HTTP_1_1).followRedirects(HttpClient.Redirect.NEVER).build();

  VideoGateway(ObjectMapper mapper) {
    json=mapper.copy().enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
  }

  private static HttpRequest.Builder api(Node node,String path) {
    return HttpRequest.newBuilder(URI.create(node.base()+path))
        .timeout(Duration.ofMillis(node.timeoutMs())).header("Accept","application/json")
        .header("Authorization",(node.vidu()?"Token ":"Bearer ")+node.key());
  }

  HttpRequest submit(Node node,Request request) throws IOException {
    var profile=node.profile();
    var model=request.model()==null?profile.models().get(request.mode()):request.model();
    if (!profile.models().containsKey(request.mode()) || !com.dreamspace.shared.images.ImageAdapter.validModel(model) || ("text".equals(request.mode()))!=(request.dataUri()==null))
      throw new IOException("Unsupported video mode");
    var builder=api(node,profile.submitPath()).header("Content-Type","application/json");
    var body=json.createObjectNode().put("model",model);
    if (!request.materials().isEmpty()) {
      var limits=VideoMaterials.of(node.protocol(),model);
      if (limits==null || !"text".equals(request.mode())) throw new IOException("Unsupported video references");
      try { limits.validate(request.materials(),request.prompt()); }
      catch (IllegalArgumentException invalid) { throw new IOException("Invalid video references"); }
      boolean muse=VideoProfile.MUSE.equals(node.protocol());
      for (var item:request.materials()) {
        if (item.url()==null) throw new IOException("Missing reference link");
        String field=item.kind().equals("image")?"images":"videos";
        body.withArray((muse?"reference_":"")+field).add(item.url());
      }
    }
    if (profile.videoTasks()) {
      if (!profile.accepts(request.mode(),request.ratio(),request.resolution(),request.seconds()))
        throw new IOException("Unsupported video parameters");
      body.put("prompt",request.prompt()).put("duration",request.seconds())
          .put("resolution",request.resolution()).put("aspect_ratio",request.ratio());
    } else if (node.vidu()) {
      body.putArray("images").add(request.dataUri());
      body.put("prompt",request.prompt()).put("duration",request.seconds()).put("resolution",request.resolution()).put("audio",false);
    } else {
      builder.header("X-DashScope-Async","enable");
      var input=body.putObject("input").put("prompt",request.prompt());
      var parameters=body.putObject("parameters").put("duration",request.seconds())
          .put("resolution",request.resolution().toUpperCase(Locale.ROOT));
      if (request.dataUri()==null) parameters.put("ratio",request.ratio());
      else input.put("img_url",request.dataUri());
    }
    return builder.POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body))).build();
  }

  Reply send(Node node,HttpRequest request) throws IOException, InterruptedException {
    var response=client.send(request,HttpResponse.BodyHandlers.ofInputStream());
    int status=response.statusCode();
    JsonNode data=body(response,node.timeoutMs());
    if (node.profile().videoTasks()) {
      String id=data.path("id").textValue();
      if (status/100==2 && validId(id)) return new Reply(Outcome.ACCEPTED,id,null,null);
      // There is no idempotency contract. A missing receipt must never trigger a second POST.
      if (!data.has("id") && data.path("error").isObject() && Set.of(400,401,403,404,422).contains(status))
        return Reply.of(Outcome.DECLINED);
      return Reply.of(Outcome.UNKNOWN);
    }
    JsonNode result=node.vidu()?data:data.path("output");
    String id=result.path("task_id").textValue();
    if (status>=200 && status<300 && validId(id))
      return new Reply(Outcome.ACCEPTED,id,null,null);
    if (!data.has("task_id") && !result.has("task_id") && data.path("accepted").isBoolean()
        && !data.path("accepted").booleanValue() && data.path("code").isTextual()) {
      if (status==429 && data.path("retryable").isBoolean() && data.path("retryable").booleanValue())
        return Reply.of(Outcome.BUSY);
      if (Set.of(400,401,403,404,422,429).contains(status)) return Reply.of(Outcome.DECLINED);
    }
    return Reply.of(Outcome.UNKNOWN);
  }

  static boolean validId(String id) {return id!=null && id.matches("[a-zA-Z0-9_-]{1,160}");}

  Reply poll(Node node,String id) throws IOException, InterruptedException {
    if (!validId(id)) throw new IOException("Invalid channel receipt");
    var request=api(node,node.profile().queryPath().replace("{task_id}",id)).GET().build();
    var response=client.send(request,HttpResponse.BodyHandlers.ofInputStream());
    var data=body(response,node.timeoutMs());
    if (node.profile().videoTasks()) {
      if (response.statusCode()!=200 || !id.equals(data.path("id").textValue())) return Reply.of(Outcome.UNKNOWN);
      return switch (data.path("status").asText("")) {
        case "queued","in_progress" -> Reply.of(Outcome.RUNNING);
        case "failed","cancelled","canceled" -> Reply.of(Outcome.FAILED);
        // No signed URL or expiry is promised. The two-hour limit is our local recovery window.
        case "completed" -> new Reply(Outcome.LOCATED,id,contentUrl(node,id),Instant.now().plus(Duration.ofHours(2)));
        default -> Reply.of(Outcome.UNKNOWN);
      };
    }
    var result=node.vidu()?data:data.path("output");
    if (response.statusCode()!=200 || !id.equals(result.path("task_id").textValue()))
      return Reply.of(Outcome.UNKNOWN);
    JsonNode file;
    if (node.vidu()) {
      switch(result.path("state").asText("")) {
        case "created","queueing","processing" -> { return Reply.of(Outcome.RUNNING); }
        case "failed","canceled" -> { return Reply.of(Outcome.FAILED); }
        case "success" -> {
          var list=result.path("creations");
          if (!list.isArray() || list.size()!=1) return Reply.of(Outcome.INVALID);
          file=list.get(0);
        }
        default -> { return Reply.of(Outcome.UNKNOWN); }
      }
    } else {
      switch(result.path("task_status").asText("")) {
        case "PENDING","RUNNING" -> { return Reply.of(Outcome.RUNNING); }
        case "FAILED","CANCELED" -> { return Reply.of(Outcome.FAILED); }
        case "SUCCEEDED" -> file=result;
        default -> { return Reply.of(Outcome.UNKNOWN); }
      }
    }
    String url=file.path(node.vidu()?"url":"video_url").textValue();
    if (!allowed(node.base(),url)) return Reply.of(Outcome.INVALID);
    try {
      Instant expires=Instant.parse(file.path("expires_at").asText(""));
      return new Reply(Outcome.LOCATED,id,url,expires);
    } catch (DateTimeException missing) { return Reply.of(Outcome.INVALID); }
  }

  static boolean allowed(String base,String url) {
    if (url==null || url.length()>8192) return false;
    try {
      var host=URI.create(base);
      var result=URI.create(url);
      return host.getHost()!=null && host.getHost().equalsIgnoreCase(result.getHost())
          && host.getScheme().equals(result.getScheme()) && host.getPort()==result.getPort()
          && result.getRawUserInfo()==null && result.getRawFragment()==null && !result.getRawPath().isBlank()
          && ("https".equals(host.getScheme()) || "http".equals(host.getScheme())
              && Set.of("127.0.0.1","localhost").contains(host.getHost()));
    } catch (IllegalArgumentException invalid) {return false;}
  }

  private static void limit(InputStream stream,int ms) {
    CompletableFuture.delayedExecutor(ms,TimeUnit.MILLISECONDS).execute(()->{
      try {stream.close();} catch(IOException ignored) {}
    });
  }

  private JsonNode body(HttpResponse<InputStream> response,int ms) throws IOException {
    try (var stream=response.body()) {
      limit(stream,ms);
      byte[] bytes=stream.readNBytes(65537);
      if (bytes.length>65536) throw new IOException("Oversized response");
      var body=json.readTree(bytes);
      if (body==null || !body.isObject()) throw new IOException("Missing response");
      return body;
    }
  }

  private static String contentUrl(Node node,String id) throws IOException {
    if (!validId(id)) throw new IOException("Invalid channel receipt");
    return node.base()+node.profile().queryPath().replace("{task_id}",id)+"/content";
  }

  void download(Node node,String id,String url,Path file) throws IOException,InterruptedException {
    if (!node.profile().videoTasks()) { download(node.base(),url,file); return; }
    String target=contentUrl(node,id);
    if (!target.equals(url) || !allowed(node.base(),target)) throw new IOException("Mismatched video content");
    var request=HttpRequest.newBuilder(URI.create(target)).timeout(Duration.ofSeconds(60))
        .header("Authorization","Bearer "+node.key()).header("Accept","video/mp4").GET().build();
    transfer(request,file);
  }

  void download(String base,String url,Path file) throws IOException,InterruptedException {
    if (!allowed(base,url)) throw new IOException("Result origin mismatch");
    var request=HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(60)).GET().build();
    transfer(request,file);
  }

  private void transfer(HttpRequest request,Path file) throws IOException,InterruptedException {
    var response=client.send(request,HttpResponse.BodyHandlers.ofInputStream());
    try(var stream=response.body()) {
      limit(stream,90_000);
      String type=response.headers().firstValue("Content-Type").orElse("").split(";",2)[0].strip();
      long size=response.headers().firstValueAsLong("Content-Length").orElse(-1);
      if (response.statusCode()!=200 || !"video/mp4".equalsIgnoreCase(type) || size==0 || size>VideoMedia.LIMIT)
        throw new IOException("Invalid media response");
      try (var out=Files.newOutputStream(file,StandardOpenOption.CREATE_NEW)) {
        byte[] block=new byte[65536];
        long length=0;
        for (int n;(n=stream.read(block))!=-1;) {
          length+=n;
          if (length>VideoMedia.LIMIT) throw new IOException("Media too large");
          out.write(block,0,n);
        }
        if (length==0 || size!=-1 && size!=length) throw new IOException("Incomplete download");
      }
    }
  }
}
