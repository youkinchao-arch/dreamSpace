package com.dreamspace.admin.models;

import java.net.URI;
import com.dreamspace.shared.images.ImageApi;
import java.util.*;

import static com.dreamspace.admin.models.ModelConfigurationValidation.*;
import static com.dreamspace.shared.images.ModelDraft.*;

/** Allow a draft to be incomplete, never contradictory or outside its pinned preset. */
final class DraftRules {
  private DraftRules() {}

  static List<String> validate(Preset preset, Config c, Keys keys) {
    if (c == null) throw bad("缺少草稿配置");
    text(c.name(), 128, "显示名称");
    optional(c.englishName(), 128, "英文名称");
    optional(c.description(), 240, "简短说明");
    optional(c.englishDescription(), 240, "英文说明");
    optional(c.provider(), 128, "渠道名称");
    optional(c.modelId(), 256, "实际型号");
    optional(c.protocol(), 64, "接入协议");
    if (c.sortOrder() < 0 || c.sortOrder() > 9999) throw bad("排序号须为 0 至 9999");
    Definition d = preset.definition();
    if (!c.protocol().isEmpty() && !d.protocol().equals(c.protocol())) throw bad("当前预设不支持该协议");
    node(c.primary(),preset);
    if (c.backup() != null) {
      node(c.backup(),preset);
      if (!c.backup().url().isBlank() && sameAddress(preset,c.primary(),c.backup())) throw bad("主备地址不能相同");
    }
    // Historical drafts keep the full source schema. Only a pinned sale schema may omit
    // fields such as complexity, and all remaining choices must also belong to the source.
    var selected=c.fields();
    var capability=preset.capability();
    var baseFields=d.fields();
    if (preset.binding()==null && capability!=null && capability.profile()==com.dreamspace.shared.images.ImageProfile.GPT25_QUALITY) {
      baseFields=new HashMap<>(baseFields);
      baseFields.put("ratio",capability.options().get("ratio"));
    }
    if (preset.binding()==null && selected!=null && !selected.keySet().equals(d.fields().keySet()) && capability!=null) {
      fields(capability.options(),selected);
      var subset=new HashMap<>(baseFields);
      subset.keySet().retainAll(capability.options().keySet());
      fields(subset,selected);
    } else fields(baseFields,selected);
    if (c.modes()==null || c.modes().isEmpty() || c.modes().stream().anyMatch(v->v==null || v.id()==null || v.fields()==null
        || v.fields().values().stream().anyMatch(Objects::isNull)))
      throw bad("请选择生成模式和参数");
    var video=preset.videoCapability();
    var modes=video!=null && !video.legacy(c)?video.modes():d.modes();
    if (c.modes().size() > modes.size())
      throw bad("请至少选择一种可用的生成模式");
    Set<String> seen = new HashSet<>();
    for (Choice mode : c.modes()) {
      if (mode == null || !seen.add(mode.id())) throw bad("生成模式重复或无效");
      Mode source = modes.stream().filter(m -> m.id().equals(mode.id())).findFirst()
          .orElseThrow(() -> bad("所选模式不在预设中"));
      fields(source.fields(), mode.fields());
      inputs(source, mode);
      if (preset.binding()!=null) {
        Choice allowed=preset.binding().choices().stream().filter(m->m.id().equals(mode.id())).findFirst().orElseThrow();
        bound(mode.totalMb(),allowed.totalMb(),10240,"素材总大小");
        mode.inputs().forEach((role,i)->{
          Input limit=allowed.inputs().get(role);
          bound(i.fileMb(),limit.fileMb(),10240,"单个文件大小");
          if (!limit.formats().isEmpty() && (i.formats().isEmpty() || !limit.formats().containsAll(i.formats())))
            throw bad("素材格式超出预设范围");
        });
      }
    }

    List<String> missing = new ArrayList<>();
    if (c.provider().isBlank()) missing.add("渠道名称");
    if (c.protocol().isBlank() && !pendingBinding(preset,c)) missing.add("接入协议");
    if (c.modelId().isBlank()) missing.add("实际型号");
    if (c.primary().url().isBlank()) missing.add("主节点地址");
    if (!keys.primary()) missing.add("主节点密钥");
    if (c.backup() != null) {
      if (c.backup().url().isBlank()) missing.add("备用节点地址");
      if (!keys.backup()) missing.add("备用节点密钥");
    }
    if (video!=null) missing.addAll(videoConnection(video,c));
    return missing;
  }

  static List<String> videoConnection(com.dreamspace.shared.video.VideoProfile profile,Config c) {
    var issues=new ArrayList<String>();
    if (!c.protocol().equals(profile.protocol()) || !c.modelId().equals(profile.model()))
      issues.add("请使用当前预设的协议与型号："+profile.model());
    for (Node node:Arrays.asList(c.primary(),c.backup())) {
      if (node==null || node.url().isBlank()) continue;
      URI uri=URI.create(node.url());
      if (!"https".equals(uri.getScheme()) && !("http".equals(uri.getScheme()) &&
          ("127.0.0.1".equals(uri.getHost()) || "localhost".equals(uri.getHost()))))
        issues.add("视频节点须使用 HTTPS（本机模拟除外）");
      if (profile.videoTasks() && uri.getPath().matches("(?i).*/(?:v[0-9]+|videos)(?:/.*)?"))
        issues.add("请填写基础地址，系统自动追加 /v1/videos");
      else if (node.url().matches("(?i).*/(?:ent/v2|api/v1)(?:/.*)?"))
        issues.add("请填写基础地址，路径由系统追加，不含 /api/v1 或 /ent/v2");
    }
    return issues;
  }

  /** Pure checks shared by the list, release preview and transaction. Never include a key or URL. */
  static List<String> adjustments(com.dreamspace.shared.images.ImageAdapter cap, Config c) {
    if (cap==null) return List.of();
    var issues=new ArrayList<String>();
    var options=cap.options();
    for (var key:List.of("quality","complexity","format","ratio","resolution","count")) {
      var selected=c.fields().get(key);
      if (selected==null) {
        if (options.containsKey(key)) issues.add("请补齐模型的必选参数");
        continue;
      }
      var unsupported=selected.stream().filter(v->!options.getOrDefault(key,List.of()).contains(v)).toList();
      if (unsupported.isEmpty()) continue;
      var name=switch(key) {
        case "quality" -> "质量";
        case "complexity" -> "复杂度";
        case "format" -> "格式";
        case "ratio" -> "画幅";
        case "resolution" -> "分辨率";
        default -> "数量";
      };
      issues.add(name+"不支持："+String.join("、",unsupported));
    }
    if (!cap.profile().supports(c.fields()) && issues.isEmpty()) issues.add("存在当前渠道不支持的参数");
    if (cap.profile().sizedRelay() && List.of("自动").equals(c.fields().get("ratio"))
        && c.fields().get("resolution").stream().anyMatch(cap.profile()::needsRatio))
      issues.add("自选分辨率还需要至少一种明确比例");
    for (var mode:c.modes()) {
      if ("reference".equals(mode.id())) {
        var ref=mode.inputs().get("image");
        if (ref==null || ref.min()!=1 || ref.max()==null || ref.max()>cap.maxReferences()
            || mode.total()!=null && mode.total()>cap.maxReferences())
          issues.add("参考图须从 1 张起，最多 "+cap.maxReferences()+" 张");
        if (cap.profile().relay() && ref!=null && (ref.formats().isEmpty()
            || !Set.of("PNG","JPEG").containsAll(ref.formats())))
          issues.add("此渠道的参考图仅支持 PNG、JPEG");
        if (ref!=null && ref.fileMb()!=null && ref.fileMb()>10
            || mode.totalMb()!=null && mode.totalMb()>cap.maxTotalMb())
          issues.add("参考图单张最多 10 MB，合计最多 "+cap.maxTotalMb()+" MB");
      } else if (!"text".equals(mode.id())) issues.add("仅支持文生图或参考图生成");
    }
    return List.copyOf(issues);
  }

  static List<String> connectionIssues(com.dreamspace.shared.images.ImageAdapter cap,Config c) {
    if (cap==null) return List.of();
    var issues=new ArrayList<String>();
    if (!cap.model().equals(c.modelId()) || !cap.protocol().equals(c.protocol()))
      issues.add("请使用预设型号 "+cap.model()+" 和匹配的接入协议");
    for (var node:Arrays.asList(c.primary(),c.backup())) {
      if (node!=null) try { ImageApi.base(node.url()); }
      catch (IllegalArgumentException invalid) { issues.add("请填写图片 API 基础地址，勿包含完整接口路径或重复版本号"); }
    }
    return issues;
  }

  private static void optional(String value, int limit, String field) {
    if (value == null || !value.equals(value.strip())) throw bad("请检查" + field + "，首尾不能有空格");
    if (!value.isEmpty()) text(value, limit, field);
  }

  private static boolean sameAddress(Preset preset, Node a, Node b) {
    return preset.video()?a.url().equals(b.url()):ImageApi.same(a.url(),b.url());
  }

  private static void node(Node node, Preset preset) {
    var capability=preset.capability();
    if (node == null || node.url() == null) throw bad("请检查节点配置");
    if (capability!=null && capability.timeoutMs()==600000) {
      if (node.timeoutMs()<1000 || node.timeoutMs()>600000) throw bad("超时时间须为 1～600 秒");
    } else timeout(node.timeoutMs());
    retries(node.maxRetries());
    if (node.url().isEmpty()) return;
    String url = baseUrl(node.url());
    if (!preset.video()) try { ImageApi.base(url); }
    catch (IllegalArgumentException invalid) { throw bad("请填写图片 API 基础地址，无需 /v1，勿包含完整接口路径或重复版本号"); }
    URI uri = URI.create(url);
    if (!url.equals(node.url()) || uri.getRawUserInfo() != null || uri.getRawQuery() != null
        || uri.getRawFragment() != null || !uri.normalize().equals(uri))
      throw bad("请填写纯 API 地址，去掉账号、查询参数、锚点、相对路径和末尾斜线");
  }

  private static void fields(Map<String,List<String>> source, Map<String,List<String>> selected) {
    if (selected == null || !source.keySet().equals(selected.keySet())) throw bad("存在未知参数或缺少必填参数");
    selected.forEach((key, values) -> {
      if (values == null || values.isEmpty() || values.stream().anyMatch(Objects::isNull) || values.size() > source.get(key).size()
          || new HashSet<>(values).size() != values.size() || !source.get(key).containsAll(values))
        throw bad("参数选项为空、重复或超出预设范围");
      if (key.equals("format") && (values.contains("GIF") || values.contains("SVG")))
        throw bad("平台暂不支持 GIF、SVG 输出，请取消这些选项");
    });
  }

  private static void inputs(Mode source, Choice choice) {
    if (choice.inputs() == null || !choice.inputs().keySet().equals(source.inputs().keySet()))
      throw bad("素材角色与模式不匹配");
    bound(choice.total(), source.total(), 64, "素材合计上限");
    bound(choice.totalMb(), null, 10240, "素材总大小");
    int required = 0;
    for (var entry : source.inputs().entrySet()) {
      Input input = choice.inputs().get(entry.getKey());
      Limit limit = entry.getValue();
      if (input == null || input.min() < limit.min() || input.min() > 64
          || (input.max() != null && input.max() < input.min())) throw bad("请检查素材必填数量和上限");
      if (input.max() == null && limit.max() != null || input.max() != null &&
          (input.max() < 0 || input.max() > (limit.max() == null ? 64 : limit.max()))) throw bad("素材上限超出当前模式");
      required += input.min();
      bound(input.fileMb(), null, 10240, "单个文件大小");
      if (input.fileMb() != null && choice.totalMb() != null && input.fileMb() > choice.totalMb())
        throw bad("单个文件上限不能超过素材总大小");
      String role = entry.getKey();
      boolean video = role.equals("video") || role.equals("source");
      boolean audio = role.equals("audio");
      if (!video && !audio && input.seconds() != null) throw bad("图片不能设置视频时长");
      bound(input.seconds(), limit.seconds(), 3600, "素材时长");
      List<String> formats = video ? List.of("MP4", "MOV", "WebM")
          : audio ? List.of("MP3", "WAV", "M4A") : List.of("PNG", "JPEG", "WebP");
      if (input.formats() == null || input.formats().size() > formats.size()
          || input.formats().stream().anyMatch(v -> v == null || !formats.contains(v))
          || new HashSet<>(input.formats()).size() != input.formats().size()) throw bad("素材格式无效或重复");
    }
    if (choice.total() != null && required > choice.total()) throw bad("必填素材数量超过合计上限");
  }

  private static void bound(Integer value, Integer preset, int max, String label) {
    if (value == null ? preset != null : value < 1 || value > (preset == null ? max : preset))
      throw bad(label + "须为正整数且不能超出预设范围");
  }

  static Keys keys(Document previous, Config next, boolean primary, boolean backup) {
    if (backup && next.backup() == null) throw bad("请先添加备用节点");
    boolean same = previous != null && previous.config().provider().equals(next.provider())
        && previous.config().protocol().equals(next.protocol());
    boolean retainPrimary = same && previous.keys().primary() && sameAddress(previous.preset(),previous.config().primary(),next.primary());
    boolean retainBackup = same && next.backup() != null && previous.keys().backup()
        && sameAddress(previous.preset(),previous.config().backup(),next.backup());
    return new Keys(primary || retainPrimary, backup || retainBackup);
  }

  // A bound preview-only preset can store credentials before its adapter exists.
  // An executable preset with a cleared protocol never qualifies.
  private static boolean pendingBinding(Preset preset, Config c) {
    return preset.binding()!=null && preset.definition().protocol().isEmpty()
        && preset.capability()==null && preset.videoCapability()==null
        && preset.definition().candidate().equals(c.modelId()) && !c.modelId().isBlank();
  }

  static void checkKeys(Preset preset, Document previous, Config config, Keys keys) {
    if ((keys.primary() && config.primary().url().isBlank()) || (keys.backup() && config.backup().url().isBlank())
        || ((keys.primary() || keys.backup()) && (config.provider().isBlank() ||
            config.protocol().isBlank() && !pendingBinding(preset,config))))
      throw bad("保存密钥前请先填写渠道、协议和对应节点地址");
    if (previous != null && (previous.keys().primary() && !keys.primary()
        || previous.keys().backup() && config.backup() != null && !keys.backup()))
      throw bad("渠道、协议或地址已改变，请重新填写对应节点密钥");
  }

  static List<String> changes(Document old, Config c, Pricing prices, boolean primary, boolean backup) {
    List<String> changes = new ArrayList<>();
    if (old == null) changes.add("从预设新建");
    else {
      Config before = old.config();
      if (!before.name().equals(c.name())) changes.add("名称：" + before.name() + " → " + c.name());
      if (!before.englishName().equals(c.englishName()) || !before.description().equals(c.description())
          || !before.englishDescription().equals(c.englishDescription())) changes.add("展示文案");
      if (before.sortOrder() != c.sortOrder() || before.preferred() != c.preferred()) changes.add("排序或默认偏好");
      if (!before.provider().equals(c.provider()) || !before.protocol().equals(c.protocol())
          || !before.modelId().equals(c.modelId())) changes.add("渠道、协议或型号");
      if (!before.primary().equals(c.primary())) changes.add("主节点");
      if (!Objects.equals(before.backup(),c.backup())) changes.add(c.backup() == null ? "移除备用节点" : "备用节点");
      if (!before.fields().equals(c.fields())) changes.add("参数及默认值");
      if (!before.modes().equals(c.modes())) changes.add("模式及素材要求");
    }
    if (primary) changes.add("主节点密钥已填写");
    if (backup) changes.add("备用密钥已填写");
    if (old == null ? !prices.rows().isEmpty() : !old.pricing().equals(prices))
      changes.add(priceDiff(old == null ? null : old.pricing(), prices));
    return changes;
  }

  private static String priceDiff(Pricing before, Pricing after) {
    List<String> diff = new ArrayList<>();
    Map<String,Price> existing = new HashMap<>();
    if (before != null) {
      if (!before.dimensions().equals(after.dimensions())) diff.add("维度已变更");
      if (!Objects.equals(before.promoStart(), after.promoStart()) ||
          !Objects.equals(before.promoEnd(), after.promoEnd())) diff.add("活动时段已变更");
      for (Price row : before.rows()) existing.put(row.spec(), row);
    }
    int added = 0, changed = 0;
    for (Price row : after.rows()) {
      Price previous = existing.remove(row.spec());
      if (previous == null) added++;
      else if (!row.equals(previous)) changed++;
    }
    if (added > 0) diff.add("新增 " + added + " 项");
    if (changed > 0) diff.add("调整 " + changed + " 项");
    if (!existing.isEmpty()) diff.add("移除 " + existing.size() + " 项");
    return diff.isEmpty() ? "独立定价" : "独立定价：" + String.join("，",diff);
  }
}
