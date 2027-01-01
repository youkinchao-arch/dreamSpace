package com.dreamspace.shared.images;

import java.util.List;
import java.util.Map;

/** I25 is a restricted synchronous product. Labels never double as pixel dimensions. */
public final class QwenImageParameters {
  public static final String MODEL = "qwen-image-3.0-pro";
  public static final String PROTOCOL = "bailian_images";
  public static final int MAX_BYTES = 10_000_000;
  public static final List<String> FORMATS = List.of("JPEG","PNG","WebP");
  public static final Map<String,List<String>> OPTIONS = Map.of(
      "ratio", List.of("1:1","4:3","3:4","16:9","9:16","3:2","2:3"),
      "resolution", List.of("1K","2K"), "count", List.of("1","2","3","4"));
  private static final Map<String,List<String>> SIZES = Map.of(
      "1:1",List.of("1024x1024","2048x2048"),
      "4:3",List.of("1024x768","2048x1536"), "3:4",List.of("768x1024","1536x2048"),
      "16:9",List.of("1024x576","2048x1152"), "9:16",List.of("576x1024","1152x2048"),
      "3:2",List.of("1056x704","2016x1344"), "2:3",List.of("704x1056","1344x2016"));
  private QwenImageParameters() {}

  public static String size(String ratio, String resolution) {
    int tier = OPTIONS.get("resolution").indexOf(resolution);
    if (tier<0 || !SIZES.containsKey(ratio)) throw new IllegalArgumentException("当前模型不支持该画幅或分辨率");
    return SIZES.get(ratio).get(tier);
  }

  public static boolean validReference(long bytes, int width, int height) {
    return bytes>0 && bytes<=MAX_BYTES && width>0 && height>0 && Math.max(width,height)<=8000
        && (long)width*height<=GptImage2Parameters.MAX_REFERENCE_PIXELS
        && Math.max(width,height)<=10L*Math.min(width,height);
  }
}
