package com.dreamspace.shared.images;

import java.util.List;
import java.util.Map;

/** Fixed ratios resolve to explicit pixels; auto is a provider choice, independent of the billing tier. */
public final class Gpt26Parameters {
  private Gpt26Parameters() {}
  public static final String AUTO="自动";
  public static final Map<String,List<String>> OPTIONS=Map.of(
      "ratio",List.of(AUTO,"1:1","3:2","2:3","16:9","9:16","4:3","3:4","5:4","4:5","21:9","9:21"),
      "resolution",List.of("1K","2K","4K"),"count",List.of("1","2","3","4"),"format",List.of("PNG"));
  private static final Map<String,List<String>> LANDSCAPE=Map.of(
      "1:1",List.of("1024x1024","2048x2048","2880x2880"),
      "5:4",List.of("1040x832","2000x1600","3200x2560"),
      "4:3",List.of("1024x768","2048x1536","3264x2448"),
      "3:2",List.of("1056x704","2016x1344","3504x2336"),
      "16:9",List.of("1280x720","2048x1152","3840x2160"),
      "21:9",List.of("1344x576","2016x864","3808x1632"));

  public static String size(String ratio,String resolution) {
    int tier=OPTIONS.get("resolution").indexOf(resolution);
    if (tier<0 || AUTO.equals(ratio) || !OPTIONS.get("ratio").contains(ratio))
      throw new IllegalArgumentException("不支持的 GPT Image 2.6 画幅或分辨率");
    boolean portrait=!LANDSCAPE.containsKey(ratio);
    String value=LANDSCAPE.get(portrait?reverse(ratio,":"):ratio).get(tier);
    return portrait?reverse(value,"x"):value;
  }

  private static String reverse(String text,String separator) {
    String[] v=text.split(separator);
    return v[1]+separator+v[0];
  }
}
