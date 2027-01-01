package com.dreamspace.user.generation;

import com.dreamspace.shared.images.GptImage2Parameters;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class PromptAspectRatio {
  // A colon can end a label (比例：4:5), but a time such as 12:4:5 is not a ratio.
  private static final Pattern RATIO = Pattern.compile(
      "(?<![\\d.])(?<!\\d[:：])([1-9]\\d*)\\s*(?:[:：xX×＊*])\\s*([1-9]\\d*)(?!\\d|[.:：]\\d)");
  private static final Pattern ALTERNATIVE = Pattern.compile("\\s*(?:或(?:者)?|和|与|以及|or|and|/|、|\\|)\\s*", Pattern.CASE_INSENSITIVE);
  private static final Pattern BEFORE = Pattern.compile("(比例|宽高比|画幅|aspect\\s*ratio|ratio|--ar|竖版|横版|方形|海报|横幅|竖屏|横屏|尺寸|分辨率|poster|banner|size|resolution)[\\s为是:=：约]*$", Pattern.CASE_INSENSITIVE);
  private static final Pattern AFTER = Pattern.compile("^\\s*(的\\s*)?(竖版|横版|画幅|比例|海报|横幅|壁纸|图片|图像|照片|画面|portrait|landscape|image|photo)", Pattern.CASE_INSENSITIVE);
  private record Preset(String name, int width, int height) {
    static Preset parse(String name) {
      String[] sides = name.split(":");
      return new Preset(name, Integer.parseInt(sides[0]), Integer.parseInt(sides[1]));
    }
  }

  // Ratios in prose are hints. Only a single unambiguous preset can override the panel.
  static String resolve(String prompt, String selected) {
    return decide(prompt, selected, GptImage2Parameters.ASPECT_RATIOS, "智能").ratio();
  }

  record Decision(String ratio, boolean fromPrompt, String notice) {}

  static Decision decide(String prompt, String selected, List<String> allowed, String defaultRatio) {
    var panel = RATIO.matcher(selected == null ? "" : selected.strip());
    List<Preset> presets=allowed.stream().filter(v->v.contains(":")).map(Preset::parse).toList();
    String candidate = panel.matches() ? preset(panel,presets) : null;
    String fallback = candidate != null && allowed.contains(candidate) ? candidate : defaultRatio;
    String explicit = null;
    int previousEnd = -1;
    String previous = null;
    var matcher = RATIO.matcher(prompt);
    while (matcher.find()) {
      // Alternatives often share just one label, e.g. "比例4:5或16:9" or "5:7 / 4:5竖版".
      String value = preset(matcher,presets);
      if (previousEnd >= 0 && ALTERNATIVE.matcher(prompt).region(previousEnd, matcher.start()).matches()
          && (value == null || !value.equals(previous))) return new Decision(fallback, false, "conflicting");
      previousEnd = matcher.end();
      previous = value;
      String before = prompt.substring(Math.max(0, matcher.start() - 18), matcher.start());
      String after = prompt.substring(matcher.end(), Math.min(prompt.length(), matcher.end() + 18));
      boolean labeled=BEFORE.matcher(before).find() || AFTER.matcher(after).find();
      boolean pixels=matcher.group(1).length()>=3 && matcher.group(2).length()>=3
          && matcher.group().matches(".*[xX×＊*].*");
      boolean standalone=(before.isBlank() || before.matches("(?s).*[，,。;；\\s（(]"))
          && (after.isBlank() || after.matches("(?s)^[，,。;；\\s）)].*"));
      // A bare time is ambiguous. Require an art label for clock-like 10:30 or 9:16 in prose.
      boolean time=before.matches("(?is).*(?:点钟|时间|时刻|上午|下午|晚上|中午|钟指向|at|from|until)\\s*$")
          || after.matches("(?is)^\\s*(?:开门|关门|开始|结束|分|am\\b|pm\\b).*");
      if (!labeled && !pixels && !(standalone && value!=null && !time)) continue;
      if (value == null || !allowed.contains(value)) return new Decision(fallback, false, "unsupported");
      if (explicit != null && !explicit.equals(value)) return new Decision(fallback, false, "conflicting");
      explicit = value;
    }
    return explicit == null ? new Decision(fallback, false, null) : new Decision(explicit, true, null);
  }

  private static String preset(Matcher ratio,List<Preset> presets) {
    // Bound both conversion and multiplication even for a prompt full of digits.
    if (ratio.group(1).length() > 9 || ratio.group(2).length() > 9) return null;
    long width = Long.parseLong(ratio.group(1));
    long height = Long.parseLong(ratio.group(2));
    for (var preset : presets) {
      if (width * preset.height() == height * preset.width()) return preset.name();
    }
    return null;
  }
}
