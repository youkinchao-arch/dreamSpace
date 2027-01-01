package com.dreamspace.shared.images;

import java.util.List;
import java.util.Locale;

/** Limits are always derived from the admitted version, including in the worker. */
public record ReferencePolicy(int maxReferences,int maxBytes,int totalBytes,List<String> formats,boolean qwen) {
  public static ReferencePolicy legacy() {
    return new ReferencePolicy(1,GptImage2Parameters.MAX_REFERENCE_BYTES,GptImage2Parameters.MAX_REFERENCE_BYTES,
        mimeTypes(QwenImageParameters.FORMATS),false);
  }

  public static ReferencePolicy of(String adapter,ModelDraft.Choice mode) {
    var profile=ImageProfile.of(adapter);
    boolean qwen=profile==ImageProfile.QWEN;
    if (!"reference".equals(mode.id()))
      throw new IllegalArgumentException("Invalid reference mode");
    var image=mode.inputs().get("image");
    int limit=Math.min(profile.references(),image.max());
    if (mode.total()!=null) limit=Math.min(limit,mode.total());
    int total=profile.totalMb();
    if (mode.totalMb()!=null) total=Math.min(total,mode.totalMb());
    int single=Math.min(10,total);
    if (image.fileMb()!=null) single=Math.min(single,image.fileMb());
    var allowed=image.formats().isEmpty()?QwenImageParameters.FORMATS:image.formats();
    return new ReferencePolicy(limit,single*1_000_000,Math.min(limit*single,total)*1_000_000,mimeTypes(allowed),qwen);
  }

  private static List<String> mimeTypes(List<String> formats) {
    return formats.stream().map(v -> "image/"+v.toLowerCase(Locale.ROOT)).toList();
  }

  public boolean allowsFile(String mime,int width,int height,long bytes) {
    return formats.contains(mime) && bytes>0 && bytes<=maxBytes && width>0 && height>0
        && (long)width*height<=GptImage2Parameters.MAX_REFERENCE_PIXELS
        && (!qwen || QwenImageParameters.validReference(bytes,width,height));
  }
}
