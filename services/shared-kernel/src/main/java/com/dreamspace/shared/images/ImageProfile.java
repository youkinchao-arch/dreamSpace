package com.dreamspace.shared.images;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** A product contract is not an upstream model name. Two offers can share the same upstream. */
public enum ImageProfile {
  GPT26("gpt_image_26",10,40,Gpt26Parameters.OPTIONS),
  GPT26_QUALITY("gpt_image_26_quality",10,40,gpt(26,true)),
  GPT25("gpt_image_25",10,40,gpt(25,false)),
  GPT25_QUALITY("gpt_image_25_quality",10,40,gpt(25,true)),
  GPT2("gpt_image_2_standard",1,10,gpt(2,false)),
  GPT2_QUALITY("gpt_image_2_quality",1,10,gpt(2,true)),
  BANANA("gemini_banana",14,14,banana(false,false)),
  BANANA_PRO("gemini_banana_pro",14,14,banana(true,false)),
  BANANA_LITE("gemini_banana_lite",14,14,banana(false,true)),
  RELAY("relay_image",1,10,relayOptions("默认")),
  RELAY_2K("relay_image_2k",1,10,relayOptions("2K")),
  GROK("relay_image_grok",1,10,RelaySizes.options("grok","默认","1K","2K")),
  SEEDREAM("relay_image_seedream",1,10,RelaySizes.options("seedream","默认","1K","1.5K","2K")),
  SEEDREAM_2K("relay_image_seedream_2k",1,10,RelaySizes.options("seedream","2K")),
  QWEN_21("relay_image_qwen21",1,10,RelaySizes.options("qwen","默认","1K")),
  Z_IMAGE("relay_image_z",1,10,RelaySizes.options("z","默认","1K","2K")),
  QWEN("qwen_image_3",3,30,QwenImageParameters.OPTIONS);

  private final String id;
  private final int references;
  private final int totalMb;
  private final Map<String,List<String>> options;

  ImageProfile(String id,int references,int totalMb,Map<String,List<String>> options) {
    this.id=id;
    this.references=references;
    this.totalMb=totalMb;
    this.options=options;
  }

  public String id() { return id; }
  public int references() { return references; }
  public int totalMb() { return totalMb; }
  public Map<String,List<String>> options() { return options; }

  public static ImageProfile of(String id) {
    for (var profile:values()) if (profile.id.equals(id)) return profile;
    throw new IllegalArgumentException("未知的图片执行协议");
  }

  private static Map<String,List<String>> gpt(int series,boolean quality) {
    var fields=new LinkedHashMap<>(Gpt26Parameters.OPTIONS);
    if (series!=26) fields.remove("format");
    else fields.put("format",List.of("PNG","JPEG","WebP"));
    if (quality) fields.put("quality",series==26?List.of("自动","低","中","高"):List.of("低","中","高"));
    if (series==25) {
      fields.put("resolution",List.of("1K","2K"));
    }
    if (series==2) {
      fields.put("resolution",GptImage2Parameters.RESOLUTIONS);
      fields.put("ratio",fields.get("ratio").stream().filter(value->Gpt26Parameters.AUTO.equals(value)
          || GptImage2Parameters.ASPECT_RATIOS.contains(value)).toList());
    }
    return Map.copyOf(fields);
  }

  private static Map<String,List<String>> banana(boolean pro,boolean lite) {
    var ratios=List.of("自动","1:1","1:4","4:1","1:8","8:1","2:3","3:2","3:4","4:3","4:5","5:4","9:16","16:9","21:9");
    return Map.of("ratio",pro?ratios.stream().filter(r->!List.of("1:4","4:1","1:8","8:1").contains(r)).toList():ratios,
        "resolution",lite?List.of("1K"):List.of("1K","2K","4K"),"count",List.of("1","2","3","4"));
  }

  private static Map<String,List<String>> relayOptions(String resolution) {
    return Map.of("ratio",List.of("默认"),"resolution",List.of(resolution),"count",List.of("1","2","3","4"));
  }

  public static final int DEFAULT_PROMPT_LENGTH=8_000;

  // I33 is shared. Match the immutable provider binding, never a public display name.
  public static boolean isZImageRelay(String adapter,String modelId) {
    return (RELAY.id.equals(adapter) || Z_IMAGE.id.equals(adapter)) && "完全无限制-Z-Image".equals(modelId);
  }

  public boolean relay() { return id.startsWith("relay_image"); }
  public boolean sizedRelay() { return relay() && this!=RELAY && this!=RELAY_2K; }
  public boolean needsRatio(String resolution) { return sizedRelay() && this!=SEEDREAM_2K && !"默认".equals(resolution); }
  public Map<String,List<String>> editFields() {
    return sizedRelay() ? Map.of("ratio",List.of("自动"),"resolution",List.of(this==SEEDREAM_2K?"2K":"默认")) : Map.of();
  }
  public boolean sequential() { return gemini() || relay(); }
  public boolean gemini() { return this==BANANA || this==BANANA_PRO || this==BANANA_LITE; }
  public boolean supports(Map<String,List<String>> fields) {
    return options.keySet().equals(fields.keySet()) && fields.entrySet().stream()
        .allMatch(e->!e.getValue().isEmpty() && options.get(e.getKey()).containsAll(e.getValue()));
  }

  public String size(String ratio,String resolution) {
    if (!options.get("ratio").contains(ratio)
        || !options.get("resolution").contains(resolution)) throw new IllegalArgumentException("不支持的画幅或分辨率");
    if (Gpt26Parameters.AUTO.equals(ratio)) return "auto";
    return switch(this) {
      case GROK, SEEDREAM, SEEDREAM_2K, QWEN_21, Z_IMAGE -> RelaySizes.pixels(ratio,resolution);
      case GPT2, GPT2_QUALITY -> GptImage2Parameters.size(ratio,resolution);
      case QWEN -> QwenImageParameters.size(ratio,resolution);
      case BANANA, BANANA_PRO, BANANA_LITE, RELAY, RELAY_2K -> "auto"; // Contract specifies a tier, not a pixel size.
      default -> Gpt26Parameters.size(ratio,resolution);
    };
  }

  private static final Map<String,String> QUALITY=Map.of("自动","auto","低","low","中","medium","高","high");
  private static final Map<String,String> FORMAT=Map.of("PNG","png","JPEG","jpeg","WebP","webp");

  public List<String> qualities(Map<String,List<String>> fields) {
    return fields.getOrDefault("quality",List.of()).stream().map(QUALITY::get).toList();
  }
  public List<String> formats(Map<String,List<String>> fields) {
    if (this==QWEN || sequential()) return List.of();
    return fields.getOrDefault("format",List.of("PNG")).stream().map(FORMAT::get).toList();
  }

  /** Use preset labels for tariff keys, canonical values for the API and the immutable task. */
  public record Output(String quality,String format,Map<String,String> priceFields) {}

  public Output output(Map<String,List<String>> fields,String quality,String format) {
    if (!supports(fields)) throw new IllegalArgumentException("已发布的规格与模型不匹配");
    var price=new LinkedHashMap<String,String>();
    if (fields.containsKey("quality")) price.put("quality",label(fields.get("quality"),QUALITY,quality));
    else if (quality!=null) throw new IllegalArgumentException("当前模型不支持自选质量");
    if (this==GPT26_QUALITY) {
      var allowed=fields.get("format");
      if (format==null && allowed.size()==1) format=FORMAT.get(allowed.getFirst());
      price.put("format",label(allowed,FORMAT,format));
    } else {
      if (format!=null) throw new IllegalArgumentException("当前模型不支持自选格式");
      if (this==GPT26) price.put("format","PNG");
      if (this!=QWEN && !sequential()) format="png";
    }
    return new Output(this==GPT26?"auto":quality,format,Map.copyOf(price));
  }

  private static String label(List<String> allowed,Map<String,String> codes,String value) {
    return allowed.stream().filter(key->value!=null && value.equals(codes.get(key))).findFirst()
        .orElseThrow(()->new IllegalArgumentException("请选择当前模型已开放的质量和输出格式"));
  }

  public Output validateOutput(Map<String,List<String>> fields,String quality,String format) {
    Output expected=output(fields,fields.containsKey("quality")?quality:null,this==GPT26_QUALITY?format:null);
    if (!Objects.equals(quality,expected.quality()) || !Objects.equals(format,expected.format()))
      throw new IllegalArgumentException("无效的质量或格式快照");
    return expected;
  }
}
