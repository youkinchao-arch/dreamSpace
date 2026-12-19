package com.dreamspace.user.generation;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Pattern;

final class PromptAspectRatio {
  private static final Pattern RATIO = Pattern.compile("(?<![\\d:.：])([1-9]\\d{0,2})\\s*[:：]\\s*([1-9]\\d{0,2})(?![\\d:：])");
  private static final List<String> SUPPORTED = List.of("21:9","16:9","3:2","4:3","1:1","3:4","2:3","9:16");
  static String resolve(String prompt, String selected) {
    var values = new LinkedHashSet<String>();
    var matcher = RATIO.matcher(prompt);
    while (matcher.find()) {
      String before = prompt.substring(Math.max(0, matcher.start()-18), matcher.start()).toLowerCase(java.util.Locale.ROOT);
      String after = prompt.substring(matcher.end(), Math.min(prompt.length(), matcher.end()+10)).toLowerCase(java.util.Locale.ROOT);
      // Distinguish explicit composition instructions from timestamps or unrelated numeric text.
      if (!(before.matches("(?s).*(比例|宽高比|画幅|aspect\\s*ratio|ratio|--ar|竖版|横版|方形)[\\s为是:=：]*$")
          || after.matches("(?s)^\\s*(的\\s*)?(竖版|横版|画幅|比例|图片|图像|照片|画面|portrait|landscape|image|photo).*"))) continue;
      int a=Integer.parseInt(matcher.group(1)), b=Integer.parseInt(matcher.group(2));
      String normalized=SUPPORTED.stream().filter(r -> { var p=r.split(":"); return a*Integer.parseInt(p[1])==b*Integer.parseInt(p[0]); }).findFirst().orElse(null);
      if (normalized == null) throw new GenerationTaskService.InvalidTaskException("提示词要求的画面比例暂不支持，请使用参数面板提供的比例");
      values.add(normalized);
    }
    if (values.size()>1) throw new GenerationTaskService.InvalidTaskException("提示词包含多个冲突的画面比例，请明确保留一个比例");
    return values.isEmpty() ? selected : values.iterator().next();
  }
}
