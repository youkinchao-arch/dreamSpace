package com.dreamspace.shared.images;

import com.dreamspace.shared.credits.PricingWindow;
import java.time.Instant;
import java.util.*;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static com.dreamspace.shared.images.ModelDraft.*;

/** Enumerates only legal combinations within each mode. The client cannot submit totals or fallback prices. */
public final class DraftPricing {
  private static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
  public static final int MAX_ROWS = 2048;
  private static final List<String> AXES = List.of("mode","resolution","quality","complexity","format",
      "ratio","duration","references","audio","source");

  public record Matrix(Set<String> specs, Map<String,Price> rows) {
    public int missing() { return specs.size() - rows.size(); }
  }
  public record Estimate(Quote quote, String spec, List<String> missingInputs) {}

  public static Matrix validate(Preset preset, Config config, Pricing pricing) {
    return validate(preset.video(),config,pricing);
  }

  public static Matrix validate(boolean video, Config config, Pricing pricing) {
    if (pricing == null || pricing.dimensions() == null || pricing.rows() == null
        || pricing.rows().size() > MAX_ROWS) throw bad("请检查价格表，最多支持 2048 个规格");
    Set<String> available = new HashSet<>(config.fields().keySet());
    available.add("mode");
    for (Choice mode : config.modes()) {
      available.addAll(mode.fields().keySet());
      if (!video && mode.inputs().containsKey("image")) available.add("references");
      if (mode.inputs().containsKey("audio")) available.add("audio");
      if (mode.inputs().containsKey("source") || mode.inputs().containsKey("video")) available.add("source");
    }
    List<String> dims = pricing.dimensions();
    if (!available.containsAll(dims) || !AXES.stream().filter(dims::contains).toList().equals(dims))
      throw bad("计价维度无效、重复或与当前模式不匹配");
    Set<String> specs = new LinkedHashSet<>();
    for (Choice choice : config.modes()) {
      Map<String,List<String>> values = new HashMap<>(config.fields());
      values.putAll(choice.fields());
      values.put("mode", List.of(choice.id()));
      Input images = choice.inputs().get("image");
      if (dims.contains("references")) {
        List<String> counts = new ArrayList<>();
        if (images != null && images.max() == null) throw bad("按参考图数量定价前请设置图片上限");
        int end = images == null ? 0 : images.max();
        if (choice.total() != null) end = Math.min(end, choice.total());
        for (int i = images == null ? 0 : images.min(); i <= end; i++) counts.add(String.valueOf(i));
        values.put("references", counts);
      }
      // Account for combined material limits (one source + one audio may be impossible).
      for (int audio : flags(choice, "audio", dims.contains("audio"))) {
        for (int source : flags(choice, sourceRole(choice), dims.contains("source"))) {
          if (!fits(choice, audio, source)) continue;
          values.put("audio", List.of(String.valueOf(audio)));
          values.put("source", List.of(String.valueOf(source)));
          expand(specs, values, dims, 0, "");
        }
      }
    }
    if (specs.isEmpty()) throw bad("没有符合素材限制的可用规格");
    Map<String,Price> rows = new HashMap<>();
    boolean promo = false;
    for (Price row : pricing.rows()) {
      if (row == null || !specs.contains(row.spec()) || rows.put(row.spec(),row) != null)
        throw bad("价格表存在重复或未开放的规格，请检查计价维度");
      if (video ? !"second".equals(row.unit()) && !"clip".equals(row.unit()) : !"image".equals(row.unit()))
        throw bad("图片按张，视频按段或按秒计费");
      if (!valid(row.points()) || row.promo() != null && !valid(row.promo()))
        throw bad("单价和活动价须为 1 至 1000000 的整数点数");
      promo |= row.promo() != null;
    }
    if (promo || pricing.promoStart() != null || pricing.promoEnd() != null) {
      if (!promo || pricing.promoStart() == null || pricing.promoEnd() == null ||
          !pricing.promoStart().isBefore(pricing.promoEnd())) throw bad("请填写活动价和有效的起止时间");
    }
    return new Matrix(specs, rows);
  }

  private static String sourceRole(Choice c) { return c.inputs().containsKey("source") ? "source" : "video"; }

  private static int[] flags(Choice choice, String role, boolean priced) {
    Input input = choice.inputs().get(role);
    if (input == null || Objects.equals(input.max(),0)) return new int[]{0};
    if (input.min() > 0) return new int[]{1};
    return priced ? new int[]{0,1} : new int[]{0};
  }

  private static boolean fits(Choice choice, int audio, int source) {
    if (choice.total() == null) return true;
    int count = 0;
    for (var e : choice.inputs().entrySet()) {
      int flag = switch (e.getKey()) { case "audio" -> audio; case "video", "source" -> source; default -> 0; };
      count += Math.max(flag,e.getValue().min());
    }
    return count <= choice.total();
  }

  private static boolean valid(int value) { return value > 0 && value <= 1_000_000; }

  private static void expand(Set<String> result, Map<String,List<String>> values, List<String> dims,
                             int index, String prefix) {
    if (index == dims.size()) {
      result.add(prefix.isEmpty() ? "base" : prefix);
      if (result.size() > MAX_ROWS) throw bad("组合超过 2048 行，请减少计价维度或可用选项");
      return;
    }
    String key = dims.get(index);
    for (String value : values.get(key)) {
      expand(result, values, dims, index+1, prefix + (index == 0 ? "" : "|") + key + "=" + value);
    }
  }

  public static String specification(List<String> dimensions,Map<String,String> values) {
    return dimensions.stream().map(k -> k + "=" + java.util.Objects.requireNonNull(values.get(k)))
        .reduce((a,b) -> a + "|" + b).orElse("base");
  }

  public static Estimate estimate(Config c, Pricing pricing, Matrix matrix, Selection s, Instant now) {
    if (s == null || s.values() == null || s.inputs() == null) throw bad("请先选择预览参数");
    Choice choice = c.modes().stream().filter(m -> m.id().equals(s.mode())).findFirst()
        .orElseThrow(() -> bad("该模式未开放"));
    Map<String,List<String>> fields = new HashMap<>(c.fields());
    fields.putAll(choice.fields());
    if (!fields.keySet().equals(s.values().keySet()) || !choice.inputs().keySet().containsAll(s.inputs().keySet()))
      throw bad("预览包含未知选项或缺少必填参数");
    fields.forEach((k,options) -> {
      if (!options.contains(s.values().get(k))) throw bad("预览选项不在当前开放范围内");
    });
    List<String> missing = new ArrayList<>();
    int sum = 0;
    Map<String,Integer> counts = new HashMap<>();
    for (var entry : choice.inputs().entrySet()) {
      Integer count = s.inputs().getOrDefault(entry.getKey(),0);
      Input limit = entry.getValue();
      int max = limit.max()==null ? 64 : limit.max();
      if (count == null || count < 0 || count > max) throw bad("预览素材数量应为 0 至 " + max + " 份");
      if (count < limit.min()) missing.add(entry.getKey());
      int expected = Math.max(count,limit.min());
      counts.put(entry.getKey(),expected);
      sum += expected;
    }
    if (choice.total() != null && sum > choice.total()) throw bad("预览素材超过该模式合计上限");
    Map<String,String> values = new HashMap<>(s.values());
    values.put("mode", s.mode());
    values.put("references", counts.getOrDefault("image",0).toString());
    values.put("audio", counts.getOrDefault("audio",0) > 0 ? "1" : "0");
    values.put("source", counts.getOrDefault(sourceRole(choice),0) > 0 ? "1" : "0");
    String spec = specification(pricing.dimensions(),values);
    if (!matrix.specs().contains(spec)) throw bad("当前参数组合不可用");
    Price row = matrix.rows().get(spec);
    if (row == null) return new Estimate(null,spec,missing);
    boolean promo = row.promo() != null && PricingWindow.active(pricing.promoStart(),pricing.promoEnd(),now);
    int points = promo ? row.promo() : row.points();
    int seconds = Integer.parseInt(values.getOrDefault("duration","0"));
    int count = Integer.parseInt(values.get("count"));
    int single = row.unit().equals("second") ? Math.multiplyExact(points,seconds) : points;
    return new Estimate(new Quote(spec,row.unit(),points,promo,seconds,count,single,(long) single*count),spec,missing);
  }
}
