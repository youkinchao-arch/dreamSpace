package com.dreamspace.shared.images;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;
import static java.util.Map.entry;

/** Pinned contracts shared by publication, admission and execution. Aliases bind to an existing contract. */
public record ImageAdapter(String adapter, String model, String protocol, int maxReferences,
                           int maxTotalMb, int timeoutMs, List<String> paths) {
  public static final String GPT26=ImageProfile.GPT26.id();
  public static final String QWEN=ImageProfile.QWEN.id();
  public static final String LEGACY="gpt_image_2";
  private static final Map<String,ImageAdapter> PRESETS=Map.ofEntries(
      entry("I01",openAi(ImageProfile.GPT26,"gpt-image-2.6-flare")),
      entry("I02",openAi(ImageProfile.GPT26_QUALITY,"gpt-image-2.6-flare")),
      entry("I03",openAi(ImageProfile.GPT26,"gpt-image-2.6-sunburst")),
      entry("I04",openAi(ImageProfile.GPT26_QUALITY,"gpt-image-2.6-sunburst")),
      entry("I05",openAi(ImageProfile.GPT25,"gpt-image-2.5-flare")),
      entry("I06",openAi(ImageProfile.GPT25_QUALITY,"gpt-image-2.5-flare")),
      entry("I07",openAi(ImageProfile.GPT25,"gpt-image-2.5-sunburst")),
      entry("I08",openAi(ImageProfile.GPT25_QUALITY,"gpt-image-2.5-sunburst")),
      entry("I09",openAi(ImageProfile.GPT2,"gpt-image-2")),
      entry("I10",openAi(ImageProfile.GPT2_QUALITY,"gpt-image-2")),
      entry("I11",banana(ImageProfile.BANANA,"gemini-nano-banana-3")),
      entry("I12",banana(ImageProfile.BANANA,"gemini-nano-banana-3")),
      entry("I13",banana(ImageProfile.BANANA,"gemini-nano-banana-2.1")),
      entry("I14",banana(ImageProfile.BANANA,"gemini-nano-banana-2.1")),
      entry("I15",banana(ImageProfile.BANANA_PRO,"gemini-3-pro-image")),
      entry("I16",banana(ImageProfile.BANANA_PRO,"gemini-3-pro-image")),
      entry("I30",banana(ImageProfile.BANANA_LITE,"gemini-3.1-flash-lite-image")),
      entry("I31",banana(ImageProfile.BANANA,"gemini-3.1-flash-image")),
      entry("I32",banana(ImageProfile.BANANA,"gemini-3.1-flash-image")),
      entry("I33",openAi(ImageProfile.RELAY,"grok-imagine-image")),
      entry("I34",openAi(ImageProfile.RELAY_2K,"无限制-Seedream-5-Pro-2K")),
      entry("I35",openAi(ImageProfile.GROK,"grok-imagine-image")),
      entry("I36",openAi(ImageProfile.SEEDREAM,"seedream-5.5")),
      entry("I37",openAi(ImageProfile.SEEDREAM_2K,"无限制-Seedream-5.5-2K")),
      entry("I38",openAi(ImageProfile.QWEN_21,"完全无限制-Qwen-2.1")),
      entry("I39",openAi(ImageProfile.Z_IMAGE,"完全无限制-Z-Image")),
      entry("I25",qwen(QwenImageParameters.MODEL)), entry("I26",qwen("qwen-image-3.0")));

  public static ImageAdapter preset(String code,int version) {
    return version==1 && code!=null ? PRESETS.get(code) : null;
  }
  public static boolean validModel(String model) {
    return model!=null && model.matches("[a-zA-Z0-9㐀-䶿一-鿿][a-zA-Z0-9㐀-䶿一-鿿 ._:/-]{0,127}")
        && !model.endsWith(" ") && !model.contains("..") && !model.contains("//")
        && !model.endsWith("/") && !model.endsWith("/.") && !model.contains("/./") && !model.contains(":/");
  }

  public static ImageAdapter bound(String template,String model) {
    var base=preset(template,1);
    if (base==null || !validModel(model)) return null;
    if (base.profile().gemini())
      return model.contains("/") || model.contains(":") ? null : banana(base.profile(),model);
    return base.profile()==ImageProfile.QWEN?qwen(model):openAi(base.profile(),model);
  }

  public static boolean matches(String adapter,String protocol,String model) {
    return PRESETS.values().stream().anyMatch(a->a.adapter.equals(adapter)
        && a.protocol.equals(protocol) && a.model.equals(model));
  }
  private static ImageAdapter openAi(ImageProfile profile,String model) {
    return new ImageAdapter(profile.id(),model,"openai_images",profile.references(),profile.totalMb(),300000,
        List.of("/images/generations","/images/edits"));
  }
  /** Encode only the model path segment. JSON and multipart IDs use their original spelling. */
  public static String geminiPath(String model) {
    if (!validModel(model) || model.contains("/") || model.contains(":"))
      throw new IllegalArgumentException("Invalid Gemini model ID");
    String segment=java.net.URLEncoder.encode(model,java.nio.charset.StandardCharsets.UTF_8).replace("+","%20");
    return "/models/"+segment+":generateContent";
  }
  private static ImageAdapter banana(ImageProfile profile,String model) {
    return new ImageAdapter(profile.id(),model,"gemini_images",profile.references(),profile.totalMb(),300000,
        List.of(geminiPath(model)));
  }
  private static ImageAdapter qwen(String model) {
    var profile=ImageProfile.QWEN;
    return new ImageAdapter(profile.id(),model,QwenImageParameters.PROTOCOL,profile.references(),profile.totalMb(),
        600000,List.of("/images/generations"));
  }
  public ImageProfile profile() { return ImageProfile.of(adapter); }

  @JsonProperty(access=JsonProperty.Access.READ_ONLY)
  public Map<String,Map<String,String>> sizes() {
    var result=new java.util.LinkedHashMap<String,Map<String,String>>();
    for (String resolution:options().get("resolution")) {
      var table=new java.util.LinkedHashMap<String,String>();
      for (String ratio:options().get("ratio")) if (!Gpt26Parameters.AUTO.equals(ratio))
        table.put(ratio,profile().size(ratio,resolution));
      result.put(resolution,table);
    }
    return result;
  }

  @JsonProperty(access=JsonProperty.Access.READ_ONLY)
  public Map<String,List<String>> options() { return profile().options(); }

  @JsonProperty(access=JsonProperty.Access.READ_ONLY)
  public String fixedFormat() {
    return profile().sequential() || profile()==ImageProfile.QWEN || options().containsKey("format")?null:"PNG";
  }
}
