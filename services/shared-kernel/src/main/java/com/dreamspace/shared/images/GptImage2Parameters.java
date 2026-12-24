package com.dreamspace.shared.images;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Canonical product-to-API contract for the approved GPT Image 2 workflow. */
public final class GptImage2Parameters {
  public static final List<String> ASPECT_RATIOS = List.of("智能", "21:9", "16:9", "3:2", "4:3", "1:1", "4:5", "3:4", "2:3", "9:16");
  public static final List<String> RESOLUTIONS = List.of("2K", "4K");
  public static final List<Integer> IMAGE_COUNTS = List.of(1, 2, 3, 4, 5, 6, 7, 8);
  public static final List<String> QUALITIES = List.of("auto", "low", "medium", "high");
  public static final List<String> OUTPUT_FORMATS = List.of("png", "jpeg", "webp");
  public static final List<String> BACKGROUNDS = List.of("auto", "opaque", "transparent");
  public static final int MAX_REFERENCE_BYTES = 49_000_000;
  public static final long MAX_REFERENCE_PIXELS = 16_777_216L;

  private static final Map<String, Map<String, String>> SIZES = Map.of(
      "2K", Map.of("21:9", "2048x880", "16:9", "2048x1152", "3:2", "2048x1360", "4:3", "2048x1536",
          "1:1", "2048x2048", "4:5", "1600x2000", "3:4", "1536x2048", "2:3", "1360x2048", "9:16", "1152x2048"),
      "4K", Map.of("21:9", "3840x1648", "16:9", "3840x2160", "3:2", "3520x2352", "4:3", "3312x2480",
          "1:1", "2880x2880", "4:5", "2560x3200", "3:4", "2480x3312", "2:3", "2352x3520", "9:16", "2160x3840"));

  private GptImage2Parameters() {}

  public static String size(String aspectRatio, String resolution) {
    if ("智能".equals(aspectRatio)) return "auto";
    Map<String, String> sizes = SIZES.get(resolution);
    String value = sizes == null ? null : sizes.get(aspectRatio);
    if (value == null) throw new IllegalArgumentException("不支持的 GPT Image 2 画面尺寸");
    validateSize(value);
    return value;
  }

  public static void validateSize(String size) {
    if ("auto".equals(size)) return;
    if (size == null || !size.matches("[1-9][0-9]{0,3}x[1-9][0-9]{0,3}"))
      throw new IllegalArgumentException("GPT Image 2 尺寸格式无效");
    String[] values = size.split("x");
    int width = Integer.parseInt(values[0]);
    int height = Integer.parseInt(values[1]);
    if (width % 16 != 0 || height % 16 != 0 || width > 3840 || height > 3840
        || (long) width * height > 8_294_400L || (long) width * height < 655_360L
        || (double) width / height < 1.0 / 3.0 || (double) width / height > 3.0)
      throw new IllegalArgumentException("GPT Image 2 尺寸超出支持范围");
  }

  public static String effectiveResolution(String aspectRatio, String requestedResolution) {
    if (!ASPECT_RATIOS.contains(aspectRatio) || !RESOLUTIONS.contains(requestedResolution))
      throw new IllegalArgumentException("不支持的画面比例或分辨率");
    // "auto" only controls the provider's size. The selected tier is the billing snapshot.
    return requestedResolution;
  }

  public static Parameters normalize(String aspectRatio, String resolution, String quality,
      String outputFormat, Integer outputCompression, String background) {
    String effectiveResolution = effectiveResolution(aspectRatio, resolution);
    String normalizedQuality = quality == null || quality.isBlank() ? "auto" : quality;
    String normalizedFormat = outputFormat == null || outputFormat.isBlank() ? "png" : outputFormat.toLowerCase(java.util.Locale.ROOT);
    String normalizedBackground = background == null || background.isBlank() ? "opaque" : background;
    Integer normalizedCompression = outputCompression;
    if (!QUALITIES.contains(normalizedQuality) || !OUTPUT_FORMATS.contains(normalizedFormat)
        || !BACKGROUNDS.contains(normalizedBackground)) throw new IllegalArgumentException("GPT Image 2 参数值无效");
    if (normalizedCompression != null && (normalizedCompression < 0 || normalizedCompression > 100))
      throw new IllegalArgumentException("图片压缩参数必须在 0–100 之间");
    if (normalizedCompression != null && normalizedFormat.equals("png"))
      throw new IllegalArgumentException("PNG 不支持输出压缩参数");
    if (normalizedBackground.equals("transparent") && normalizedFormat.equals("jpeg"))
      throw new IllegalArgumentException("透明背景仅支持 PNG 或 WebP");
    // Compression only applies to JPEG and WebP; omitted on the upstream request otherwise.
    if (normalizedFormat.equals("png")) normalizedCompression = null;
    return new Parameters(size(aspectRatio, effectiveResolution), effectiveResolution,
        normalizedQuality, normalizedFormat, normalizedCompression, normalizedBackground);
  }

  public static boolean supportedReferenceMime(String mime) {
    return Objects.equals(mime, "image/png") || Objects.equals(mime, "image/jpeg") || Objects.equals(mime, "image/webp");
  }

  public record Parameters(String size, String resolution, String quality, String outputFormat,
                           Integer outputCompression, String background) {}
}
