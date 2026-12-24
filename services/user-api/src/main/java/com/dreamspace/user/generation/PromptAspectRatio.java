package com.dreamspace.user.generation;

import com.dreamspace.shared.images.GptImage2Parameters;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class PromptAspectRatio {
  // A colon can end a label (比例：4:5), but a time such as 12:4:5 is not a ratio.
  private static final Pattern RATIO = Pattern.compile(
      "(?<![\\d.])(?<!\\d[:：])([1-9]\\d*)\\s*[:：]\\s*([1-9]\\d*)(?!\\d|[.:：]\\d)");
  private static final Pattern ALTERNATIVE = Pattern.compile("\\s*(?:或(?:者)?|or|/|、|\\|)\\s*", Pattern.CASE_INSENSITIVE);
  private static final Pattern BEFORE = Pattern.compile("(比例|宽高比|画幅|aspect\\s*ratio|ratio|--ar|竖版|横版|方形)[\\s为是:=：约]*$", Pattern.CASE_INSENSITIVE);
  private static final Pattern AFTER = Pattern.compile("^\\s*(的\\s*)?(竖版|横版|画幅|比例|图片|图像|照片|画面|portrait|landscape|image|photo)", Pattern.CASE_INSENSITIVE);
  private static final List<Preset> PRESETS = GptImage2Parameters.ASPECT_RATIOS.stream()
      .filter(value -> value.contains(":")).map(Preset::parse).toList();

  private record Preset(String name, int width, int height) {
    static Preset parse(String name) {
      String[] sides = name.split(":");
      return new Preset(name, Integer.parseInt(sides[0]), Integer.parseInt(sides[1]));
    }
  }

  // Ratios in prose are hints. Only a single unambiguous preset can override the panel.
  static String resolve(String prompt, String selected) {
    var panel = RATIO.matcher(selected == null ? "" : selected.strip());
    String fallback = panel.matches() ? preset(panel) : null;
    if (fallback == null) fallback = "智能";
    String explicit = null;
    int previousEnd = -1;
    String previous = null;
    var matcher = RATIO.matcher(prompt);
    while (matcher.find()) {
      // Alternatives often share just one label, e.g. "比例4:5或16:9" or "5:7 / 4:5竖版".
      String value = preset(matcher);
      if (previousEnd >= 0 && ALTERNATIVE.matcher(prompt).region(previousEnd, matcher.start()).matches()
          && (value == null || !value.equals(previous))) return fallback;
      previousEnd = matcher.end();
      previous = value;
      String before = prompt.substring(Math.max(0, matcher.start() - 18), matcher.start());
      String after = prompt.substring(matcher.end(), Math.min(prompt.length(), matcher.end() + 18));
      if (!BEFORE.matcher(before).find() && !AFTER.matcher(after).find()) continue;
      if (value == null || (explicit != null && !explicit.equals(value))) return fallback;
      explicit = value;
    }
    return explicit == null ? fallback : explicit;
  }

  private static String preset(Matcher ratio) {
    // Bound both conversion and multiplication even for a prompt full of digits.
    if (ratio.group(1).length() > 9 || ratio.group(2).length() > 9) return null;
    long width = Long.parseLong(ratio.group(1));
    long height = Long.parseLong(ratio.group(2));
    for (var preset : PRESETS) {
      if (width * preset.height() == height * preset.width()) return preset.name();
    }
    return null;
  }
}
