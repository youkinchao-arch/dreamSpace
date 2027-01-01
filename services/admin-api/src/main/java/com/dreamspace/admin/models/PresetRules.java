package com.dreamspace.admin.models;

import com.dreamspace.shared.images.DraftPricing;
import com.dreamspace.shared.images.ImageAdapter;
import java.util.*;
import static com.dreamspace.shared.images.ModelDraft.*;
import static com.dreamspace.admin.models.ModelConfigurationValidation.*;

/** A template is always an original V1 contract. Only its safe subset and upstream aliases are editable. */
final class PresetRules {
  private PresetRules() {}

  record Operation(UUID requestId,String action,String code,int expectedRevision,Parameters parameters) {}
  record Parameters(String template,String provider,String name,Map<String,String> models,
                    Map<String,List<String>> fields,List<Choice> modes,List<String> dimensions) {}
  record Receipt(String code,int version,int revision,boolean archived) {}

  static void check(Operation op) {
    if (op.requestId()==null || op.action()==null || !Set.of("create","archive","restore","version").contains(op.action()))
      throw bad("缺少预设操作或请求标识");
    boolean create="create".equals(op.action());
    if (create ? op.code()!=null || op.expectedRevision()!=0 :
        op.code()==null || op.code().isBlank() || op.expectedRevision()<1)
      throw bad("请检查预设编号与修订号");
    boolean write=create || "version".equals(op.action());
    if (write!=(op.parameters()!=null) || write && op.parameters().template()==null)
      throw bad("请检查操作和兼容模板");
  }

  static Preset build(Parameters p,Preset template,String code,int version) {
    if (template.binding()!=null || template.version()!=1) throw bad("请选择内置兼容模板");
    String provider=text(p.provider(),128,"厂商"), name=text(p.name(),128,"预设名称");
    var image=template.capability();
    var video=template.videoCapability();
    var base=template.definition();
    var modes=video==null?base.modes():video.modes();
    String protocol=video==null?base.protocol():video.protocol();
    var models=p.models();
    if (models==null || models.isEmpty() || models.values().stream().anyMatch(v->!ImageAdapter.validModel(v)))
      throw bad("实际型号请用中文、英文字母或数字开头，最多 128 字符。可含内部空格，不能含网址、相对路径或查询参数。");
    if (image!=null && ImageAdapter.bound(template.code(),models.get("image"))==null)
      throw bad("Gemini 实际型号不能含斜杠或冒号");

    // Validate against the same source, applied protocol and pricing bounds as a draft.
    Config config=new Config(name,"","","",0,false,provider,protocol,"",
        new Node("",30000,0),null,p.fields(),p.modes());
    DraftRules.validate(template,config,new Keys(false,false));
    var issues=image!=null?DraftRules.adjustments(image,config):video!=null?video.adjustments(config):List.<String>of();
    if (!issues.isEmpty()) throw bad(issues.getFirst());
    if (p.dimensions()==null || p.dimensions().stream().anyMatch(Objects::isNull)) throw bad("请检查计价维度");
    if (video!=null && !p.dimensions().containsAll(List.of("mode","resolution","duration")))
      throw bad("视频必须按模式、清晰度和时长定价");
    DraftPricing.validate(template,config,new Pricing(p.dimensions(),List.of(),null,null));
    List<String> keys=template.video()?p.modes().stream().map(Choice::id).toList():List.of("image");
    if (!models.keySet().equals(new HashSet<>(keys))) throw bad("每个已选模式须填写对应的实际型号");
    String label=String.join(" / ",keys.stream().map(models::get).distinct().toList());
    if (label.length()>256) throw bad("各模式型号合并后不能超过 256 字符");
    List<Mode> selected=p.modes().stream().map(c->{
      var source=modes.stream().filter(m->m.id().equals(c.id())).findFirst().orElseThrow(()->bad("请选择兼容模式"));
      Map<String,Limit> inputs=new LinkedHashMap<>();
      c.inputs().forEach((role,i)->inputs.put(role,new Limit(i.min(),i.max(),i.seconds())));
      return new Mode(c.id(),source.label(),source.note(),c.fields(),inputs,c.total());
    }).toList();
    String note="使用 "+template.code()+" 的请求和计费规则。"+(image==null && video==null?"仅供试算，尚未接入执行协议。":"");
    var definition=new Definition(name,protocol,base.protocolLabel(),label,base.state(),note,p.fields(),selected,p.dimensions());
    var binding=new Binding(template.code(),provider,models,p.modes(),image==null?null:image.adapter());
    return new Preset(code,version,template.media(),name,definition,0,binding,1,false,0);
  }
}
