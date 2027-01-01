package com.dreamspace.shared.images;

import java.util.List;
import java.util.Map;

/** OpenAI-compatible text endpoints take one WxH, not the native vendor's extra fields.
 * The default tier omits size if no ratio is known; fixed ratios use the base pixel budget.
 * A dedicated 2K route keeps its own tier even when the model chooses the shape. */
final class RelaySizes {
  private RelaySizes() {}
  private static final List<String> COMMON = List.of("自动","1:1","16:9","9:16","4:3","3:4","3:2","2:3");
  static Map<String,List<String>> options(String family,String... tiers) {
    var ratios=new java.util.ArrayList<>(COMMON);
    if (family.equals("grok")) ratios.addAll(List.of("2:1","1:2","13:6","6:13","20:9","9:20"));
    if (family.equals("seedream") || family.equals("z")) {
      ratios.addAll(List.of("4:5","5:4","2:1","1:2","21:9","9:21"));
    }
    return Map.of("ratio",List.copyOf(ratios),"resolution",List.of(tiers),"count",List.of("1","2","3","4"));
  }

  static String pixels(String ratio,String resolution) {
    var parts=ratio.split(":");
    int x=Integer.parseInt(parts[0]), y=Integer.parseInt(parts[1]);
    // Square-equivalent area; round inward at the lower and upper bounds.
    // e.g. 1280x720 is below Seedream's 1K minimum, and 2736x1539 exceeds its 2K maximum.
    double unit= Math.sqrt((double)x*y);
    int scale=switch (resolution) {
      case "2K" -> (int)Math.floor(2048 / unit);
      case "1.5K" -> (int)Math.round(1536 / unit);
      case "默认","1K" -> (int)Math.ceil(1024 / unit);
      default -> throw new IllegalArgumentException("不支持的尺寸");
    };
    if (scale%2!=0) scale+="2K".equals(resolution)?-1:1;
    return (x*scale)+"x"+(y*scale);
  }
}
