package com.dreamspace.shared.video;

import java.util.*;
import static com.dreamspace.shared.images.ModelDraft.*;

/** Supported gateway contracts are narrower than the observed preset definitions. */
public record VideoProfile(String protocol, String model, String submitPath, String queryPath,
                           Map<String,String> models, Map<String,List<String>> options, List<Mode> modes) {
  public static final String VIDU = "vidu_video";
  public static final String BAILIAN = "bailian_video";
  public static final String H3 = "nyro_h3_video";
  public static final String MUSE = "nyro_muse_video";
  private static final Map<String,List<String>> FIELDS = Map.of("resolution",List.of("720p","1080p"),"count",List.of("1"));
  private static final Map<String,List<String>> SPECS = Map.of("duration",List.of("5","10"),"ratio",List.of("16:9","9:16"));
  private static final VideoProfile V11 = new VideoProfile(VIDU, "viduq4-preview",
      "/ent/v2/img2video","/ent/v2/tasks/{task_id}/creations", Map.of("first","viduq4-preview"),
      FIELDS, List.of(mode("first","首帧生视频","first")));
  private static final VideoProfile V12 = new VideoProfile(BAILIAN,"happyhorse-1.0-t2v / happyhorse-1.0-i2v",
      "/api/v1/services/aigc/video-generation/video-synthesis","/api/v1/tasks/{task_id}",
      Map.of("text","happyhorse-1.0-t2v","single","happyhorse-1.0-i2v"),
      FIELDS, List.of(mode("text","文字生视频",null), mode("single","单图生视频","image")));

  private static final VideoProfile V13 = videoTasks(H3,"MiniMax-H3-nsfw",List.of("30","20"),
      "两段提示词可用独立一行 ------ 分隔");
  private static final VideoProfile V14 = videoTasks(MUSE,"Muse Video 2.0",
      java.util.stream.IntStream.concat(java.util.stream.IntStream.of(5),
          java.util.stream.IntStream.rangeClosed(4,30).filter(n->n!=5)).mapToObj(Integer::toString).toList(),
      "支持 4 至 30 秒的整数时长");

  private static VideoProfile videoTasks(String protocol,String model,List<String> seconds,String note) {
    var text=new Mode("text","文字生视频",note,Map.of("duration",seconds,"ratio",SPECS.get("ratio")),Map.of(),null);
    return new VideoProfile(protocol,model,"/v1/videos","/v1/videos/{task_id}",Map.of("text",model),
        Map.of("resolution",List.of("720p"),"count",List.of("1")),List.of(text));
  }

  @com.fasterxml.jackson.annotation.JsonProperty(access=com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
  @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
  public VideoMaterials materials() { return VideoMaterials.of(protocol,models.get("text")); }

  public boolean videoTasks() { return H3.equals(protocol) || MUSE.equals(protocol); }

  public boolean accepts(String mode,String ratio,String resolution,int seconds) {
    return options.get("resolution").contains(resolution) && modes.stream().anyMatch(m->m.id().equals(mode)
        && m.fields().get("ratio").contains(ratio)
        && m.fields().get("duration").contains(Integer.toString(seconds)));
  }

  private static Mode mode(String id,String label,String role) {
    return new Mode(id,label,role==null?"只需提示词":"跟随图片方向，不裁剪",SPECS,
        role==null?Map.of():Map.of(role,new Limit(1,1,null)),role==null?null:1);
  }

  public static VideoProfile preset(String code,int version) {
    if (version!=1 || code==null) return null;
    return switch(code) { case "V11" -> V11; case "V12" -> V12; case "V13" -> V13; case "V14" -> V14; default -> null; };
  }

  public VideoProfile bound(Map<String,String> names,Definition definition) {
    if (!models.keySet().containsAll(names.keySet()) || names.isEmpty()
        || !names.values().stream().allMatch(com.dreamspace.shared.images.ImageAdapter::validModel))
      throw new IllegalArgumentException("Invalid video model mapping");
    return new VideoProfile(protocol,definition.candidate(),submitPath,queryPath,names,definition.fields(),definition.modes());
  }

  public static VideoProfile protocol(String protocol) {
    return switch(protocol) { case VIDU -> V11; case BAILIAN -> V12; case H3 -> V13; case MUSE -> V14;
      default -> throw new IllegalArgumentException("Unknown video protocol"); };
  }

  public static String role(String mode) {
    return switch(mode) { case "text" -> null; case "first" -> "first"; case "single" -> "image";
      default -> throw new IllegalArgumentException("Unknown video mode"); };
  }

  public boolean legacy(Config c) {
    return c.modes().stream().anyMatch(m -> !models.containsKey(m.id())
        || m.fields().getOrDefault("ratio",List.of()).contains("首帧决定画幅"));
  }

  public List<String> adjustments(Config c) {
    var issues = new ArrayList<String>();
    if (legacy(c)) issues.add(videoTasks()?"请使用文字模式，匹配的型号可选图片和视频素材":VIDU.equals(protocol)?"仅开放单首帧，需明确两种跟图画幅":"原图片参考模式需分为文字和单图并分别定价");
    limits(issues,c.fields(),options);
    for (var m:c.modes()) {
      if (!models.containsKey(m.id())) continue;
      var contract=protocol(protocol).modes().stream().filter(v->v.id().equals(m.id())).findFirst().orElseThrow();
      limits(issues,m.fields(),contract.fields());
      String role=role(m.id());
      if (role==null) continue;
      var input=m.inputs().get(role);
      if (input==null || input.min()!=1 || !Integer.valueOf(1).equals(input.max()) ||
          input.fileMb()==null || input.fileMb()>10 || input.formats().isEmpty() ||
          !Set.of("PNG","JPEG").containsAll(input.formats()) ||
          m.totalMb()!=null && m.totalMb()>10)
        issues.add("仅限 1 张 PNG / JPEG，单张和总量最多 10 MB");
    }
    return issues.stream().distinct().toList();
  }

  private static void limits(List<String> issues, Map<String,List<String>> given,Map<String,List<String>> limits) {
    given.forEach((k,values)->{
      var extra=values.stream().filter(v->!limits.getOrDefault(k,List.of()).contains(v)).toList();
      if (!extra.isEmpty()) issues.add(switch(k) {
        case "ratio" -> "画幅"; case "duration" -> "时长"; case "count" -> "段数"; default -> "清晰度";
      }+"不支持："+String.join("、",extra));
    });
  }
}
