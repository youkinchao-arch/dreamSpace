package com.dreamspace.admin.models;

import com.dreamspace.admin.models.AiTagModelAdminController.AiTagModelConfigRequest;
import com.dreamspace.admin.settings.PricingSettingsService;
import com.dreamspace.shared.images.DraftPricing;
import com.dreamspace.shared.images.ImageApi;
import com.dreamspace.shared.images.ModelDraft.*;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.dreamspace.admin.models.TransferData.*;
import static com.dreamspace.admin.models.ModelConfigurationValidation.*;

/** Pure admission/merge plan. Existing configurations are never overwritten by a partial match. */
final class TransferPlan {
  record Line(String category,int row,String name,String result,String detail) {}
  record Counts(int images,int videos,int tags,int presets,int enabled,int defaults,int pending,int added,int skipped,int conflicts) {}
  record Report(Counts counts,List<Line> lines,UUID previewId) {}
  private final JdbcTemplate db;
  private final DraftStore drafts;
  private final AiTagModelAdminController tagApi;
  private final PricingSettingsService pricing;
  private final Map<String,Preset> definitions=new LinkedHashMap<>();
  private final List<Line> lines=new ArrayList<>();
  private final Set<String> names=new HashSet<>(),defaults=new HashSet<>(),activeTypes=new HashSet<>();
  private int images,videos,enabled,pending,added,skipped,conflicts;
  final List<Template> newPresets=new ArrayList<>();
  final Map<UUID,List<Model>> newModels=new LinkedHashMap<>();
  final List<Legacy> newLegacy=new ArrayList<>();
  final List<AiTagModelConfigRequest> newTags=new ArrayList<>();
  private final TransferData data;
  PricingSettingsService.Input newTariff;

  TransferPlan(JdbcTemplate db,DraftStore drafts,AiTagModelAdminController tagApi,PricingSettingsService pricing,
               TransferData data,TransferData existing) {
    this.db=db;this.drafts=drafts;this.tagApi=tagApi;this.pricing=pricing;this.data=data;
    presets();
    var localDefinitions=new HashMap<String,String>();
    for(var p:existing.templates())localDefinitions.put(p.code(),p.media());
    for(var model:existing.models()) if(model.enabled())reserve(localDefinitions.get(model.code()),model.config().name(),model.preferred());
    for(var old:existing.legacy()) if(old.stage().equals("发布") && old.config().enabled())
      reserve("image",old.config().displayName(),old.preferred());
    models(existing);
    legacy(existing);
    tags(existing);
    tariff(existing);
    if(!defaults.containsAll(activeTypes))conflict("模型",0,"默认模型","每种启用的媒体类型必须指定一个默认模型");
  }

  Report report(UUID token) {
    return new Report(new Counts(images,videos,data.tags().size(),newPresets.size(),enabled,defaults.size(),pending,
        added,skipped,conflicts),List.copyOf(lines),token);
  }
  Preset preset(String code,int version){return definitions.get(code+":"+version);}
  private void conflict(String sheet,int number,String field,String reason){
    conflicts++;lines.add(new Line(sheet,number,field,"冲突",reason));
  }
  private void item(String type,int index,String name,boolean same,String detail){
    if(same)skipped++;else added++;
    lines.add(new Line(type,index,name,same?"跳过":"新增",detail));
  }
  private void reserve(String type,String name,boolean preferred){
    activeTypes.add(type);
    names.add(type+":"+name.strip().toLowerCase(Locale.ROOT));
    if(preferred)defaults.add(type);
  }
  private void active(String type,int number,String name,boolean preferred) {
    enabled++;
    if(names.contains(type+":"+name.strip().toLowerCase(Locale.ROOT)))
      conflict("模型",number,name,"启用列表中已有同名模型");
    if(preferred && defaults.contains(type))conflict("模型",number,name,"该分类已设置默认模型，请先处理默认冲突");
    reserve(type,name,preferred);
  }

  private void presets() {
    var templates=drafts.templates().stream().collect(Collectors.toMap(Preset::code,Function.identity()));
    Set<String> heads=new HashSet<>();
    Map<String,Integer> latest=new HashMap<>();
    Map<String,Boolean> states=new HashMap<>();
    for(var t:data.templates())if(t.parameters()!=null)latest.merge(t.code(),t.version(),Math::max);
    int n=1;
    for(var row:data.templates()){
      n++;
      try {
        if(row.version()<1 || !Set.of("image","video").contains(row.media()))throw bad("版本或分类");
        var p=row.parameters();
        Preset rebuilt;
        if(p==null) {
          if(!row.code().matches("I(0[1-9]|[12][0-9]|3[0-2])|V(0[1-9]|1[0-2])") || row.version()!=1)
            throw bad("未知内置预设");
          rebuilt=Objects.requireNonNull(templates.get(row.code()));
        } else {
          if(!row.code().matches("P[0-9a-f]{15}"))throw bad("预设编号");
          rebuilt=PresetRules.build(p,Objects.requireNonNull(templates.get(p.template())),row.code(),row.version());
        }
        if(!rebuilt.media().equals(row.media()) || definitions.putIfAbsent(row.code()+":"+row.version(),rebuilt)!=null
            || row.current()&&!heads.add(row.code())) throw bad("重复或无效的版本");
        if(p==null)continue;
        if(row.current()!=(latest.get(row.code())==row.version())
            || states.computeIfAbsent(row.code(),k->row.archived())!=row.archived())throw bad("缺失当前版或归档状态不符");
        var target=db.queryForList("select current_version,archived from model_preset_heads where code=?",row.code());
        if(target.isEmpty()){
          newPresets.add(row);
          item("预设",n,p.name(),false,"V"+row.version()+(row.archived()?" · 已归档":row.current()?" · 当前版":" · 依赖版本"));
        }
        else {
          var local=drafts.preset(row.code(),row.version());
          var b=local.binding();
          if(!new PresetRules.Parameters(b.template(),b.provider(),local.sourceName(),b.models(),local.definition().fields(),
              b.choices(),local.definition().dimensions()).equals(p) || row.current() && !target.getFirst().get("current_version").equals(row.version())
              || local.archived()!=row.archived())conflict("预设",n,row.code(),"目标站已有不同的预设或版本");
          else item("预设",n,p.name(),true,"V"+row.version()+" · 已存在");
        }
      } catch(RuntimeException invalid){conflict("预设",n,"编号 / 模板 / 参数","预设版本、型号、媒体、协议、计价或模式不匹配");}
    }
  }

  private void models(TransferData existing) {
    var local=existing.models().stream().collect(Collectors.groupingBy(Model::id));
    var groups=new LinkedHashMap<UUID,List<Model>>();
    var index=new HashMap<UUID,Integer>();
    int n=1;
    for(var model:data.models()) {
      n++;
      var group=groups.computeIfAbsent(model.id(),k->new ArrayList<>());
      index.putIfAbsent(model.id(),n);
      if(group.stream().anyMatch(x->x.stage().equals(model.stage()) || !model.code().equals(x.code())
          || x.presetVersion()!=model.presetVersion()))conflict("模型",n,"模型标识","重复版本或同一模型引用了不同的预设");
      group.add(model);
      validateModel(n,model);
    }
    for(var e:groups.entrySet()) {
      var group=e.getValue();
      group.sort(Comparator.comparing(Model::stage));
      int number=index.get(e.getKey());
      var model=group.getFirst();
      var p=preset(model.code(),model.presetVersion());
      if(p==null)continue;
      if(p.video())videos++;else images++;
      if(group.size()>1)pending++;
      String name=model.config().name();
      var target=local.get(e.getKey());
      boolean same=target!=null && target.size()==group.size() && target.containsAll(group);
      if(!same && (target!=null || !db.queryForList("select id from model_drafts where id=?",model.id()).isEmpty())) {
        conflict("模型",number,name,"本地已有不同版本或此模型已被删除");continue;
      }
      if(!same) {
        if(model.enabled())active(p.media(),number,name,model.preferred());
        newModels.put(e.getKey(),group);
      }
      item(p.video()?"视频":"图片",number,name,same,
          ("草稿".equals(model.stage())?"仅草稿":model.preferred()?"启用 · 默认":model.enabled()?"启用":"已停用")
              +(group.size()>1?" · 另有未发布修改":""));
    }
  }

  private void validateModel(int row,Model m) {
    var p=preset(m.code(),m.presetVersion());
    if(p==null) {conflict("模型",row,"预设编号 / 版本","没有对应的预设");return;}
    String field="节点地址 / 密钥";
    try {
      var c=m.config();
      var primary=apiKey(m.primary()); var backup=apiKey(m.backup());
      if(!Objects.equals(primary,m.primary()) || !Objects.equals(backup,m.backup())
          || c.backup()==null && (backup!=null || m.backupRevoked()) || m.primaryRevoked() && primary==null
          || m.backupRevoked() && backup==null)throw bad("节点");
      field="名称 / 协议 / 选项 / 主备地址";
      var missing=DraftRules.validate(p,c,new Keys(primary!=null,backup!=null));
      field="价格表 / 计价维度";
      var matrix=DraftPricing.validate(p,c,m.pricing());
      if(m.approved() && matrix.missing()!=0)throw bad("缺价");
      field="发布状态 / 默认型号";
      if(m.preferred() && !m.enabled() || m.enabled() && (m.primaryRevoked()||m.backupRevoked()))throw bad("状态");
      if(!Set.of("发布","草稿").contains(m.stage()))throw bad("版本类型");
      if(m.stage().equals("草稿")) {
        if(m.enabled() || m.primaryRevoked() || m.backupRevoked())throw bad("草稿");
        return;
      }
      field="发布版本 / 价格 / 凭据";
      if(!missing.isEmpty() || !m.approved()) throw bad("缺少配置");
      field="发布协议 / 型号 / 模式";
      if(p.video()) {
        if(p.videoCapability()==null || !p.videoCapability().adjustments(c).isEmpty()
            || !m.pricing().dimensions().containsAll(List.of("mode","resolution","duration")))throw bad("不支持");
      } else if(p.capability()==null || !DraftRules.connectionIssues(p.capability(),c).isEmpty()
          || !DraftRules.adjustments(p.capability(),c).isEmpty()) throw bad("不支持");
    } catch(RuntimeException invalid){conflict("模型",row,field,"请核对该行是否符合预设和发布要求");}
  }

  private void legacy(TransferData existing) {
    var seen=new HashSet<String>();
    var local=existing.legacy().stream().collect(Collectors.groupingBy(l->l.config().code()));
    var incoming=data.legacy().stream().collect(Collectors.groupingBy(l->l.config().code()));
    int n=1;
    for(var row:data.legacy()) {
      n++;
      var c=row.config();
      try {
        code(c.code(),"编号");code(c.provider().code(),"渠道");protocol(c.provider().protocol());
        text(c.displayName(),128,"名称");text(c.provider().name(),128,"渠道");text(c.providerModelId(),128,"型号");
        if(!seen.add(c.code()+":"+row.stage()) || c.primary()==null || apiKey(c.primary().apiKey())==null
            || c.enabled() && (row.primaryRevoked()||row.backupRevoked()) || row.preferred() && !c.enabled()) throw bad("状态");
        ModelAdminController.validateNode(c.primary());
        if(c.backup()!=null) {
          ModelAdminController.validateNode(c.backup());
          if(apiKey(c.backup().apiKey())==null||ImageApi.same(c.primary().baseUrl(),c.backup().baseUrl()))throw bad("备站");
        } else if(row.backupRevoked())throw bad("备站");
        if(row.stage().equals("发布") && (!"gpt-image-2".equals(c.providerModelId())
            || !"openai_images".equals(c.primary().protocol()) || c.backup()!=null && !"openai_images".equals(c.backup().protocol())))
          throw bad("发布型号");
        if(row.stage().equals("草稿") && (row.preferred() || c.enabled() && incoming.get(c.code()).size()==1))
          throw bad("草稿");
      } catch(RuntimeException invalid){conflict("旧版图片配置",n,"型号 / 状态 / 主备","配置无效或重复");continue;}
      var before=local.get(c.code());
      boolean same=before!=null && before.size()==incoming.get(c.code()).size() && before.containsAll(incoming.get(c.code()));
      if(!same && (before!=null || Boolean.TRUE.equals(db.queryForObject("""
          select exists(select from models m where m.code=? and (
            exists(select from model_archives a where a.model_id=m.id)
            or exists(select from image_publications i where i.model_id=m.id)))
          """,Boolean.class,c.code())))) {
        conflict("旧版图片配置",n,c.displayName(),"内部编码已存在或已删除");continue;
      }
      if(!same) {
        if(row.stage().equals("发布") && c.enabled()) active("image",n,c.displayName(),row.preferred());
        newLegacy.add(row);
      }
      if(incoming.get(c.code()).getFirst()==row)images++;
      item("旧版图片配置",n,c.displayName(),same,row.stage()+(row.preferred()?" · 默认":c.enabled()?" · 启用":" · 停用"));
    }
  }

  private void tags(TransferData existing) {
    var local=existing.tags().stream().collect(Collectors.toMap(AiTagModelConfigRequest::modelCode,Function.identity()));
    boolean active=existing.tags().stream().anyMatch(AiTagModelConfigRequest::enabled);
    Set<String> seen=new HashSet<>();
    int n=1;
    for(var tag:data.tags()) {
      n++;
      try {
        tagApi.validateConfigRequest(tag,true);
        if(!seen.add(tag.modelCode()))throw bad("重复");
      } catch(RuntimeException invalid) {conflict("标签分析",n,"编码 / 节点","配置不完整、不支持或重复");continue;}
      var current=local.get(tag.modelCode());
      boolean same=tag.equals(current);
      if(!same && (current!=null || active && tag.enabled())){
        conflict("标签分析",n,tag.displayName(),"相同编码存在不同配置，或已有其他启用模型");continue;
      }
      if(!same) {
        newTags.add(tag);
        if(tag.enabled()){enabled++;active=true;}
      }
      item("标签分析",n,tag.displayName(),same,tag.enabled()?"启用":"停用");
    }
  }

  private void tariff(TransferData existing) {
    var t=data.tariff();
    var local=pricing.get("image");
    var input=new PricingSettingsService.Input(local.version(),t.standard2k(),t.standard4k(),t.promo2k(),t.promo4k(),
        null,null,t.startsAt(),t.endsAt());
    try {pricing.validate("image",input);}
    catch(RuntimeException invalid){conflict("系统图片资费",2,"价格 / 活动","金额或活动时间无效");return;}
    if(existing.tariff().equals(t))return;
    if(local.version()>1 || existing.legacy().stream().anyMatch(l->l.config().enabled())) {
      conflict("系统图片资费",2,"旧版图片","目标站已有其他资费，请核对后再导入");return;
    }
    newTariff=input;
    item("系统图片资费",2,"旧版图片",false,"2K / 4K："+t.standard2k()+" / "+t.standard4k()+" 点");
  }
}
