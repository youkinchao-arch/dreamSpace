package com.dreamspace.admin.models;

import com.dreamspace.admin.models.AiTagModelAdminController.AiTagModelConfigRequest;
import com.dreamspace.admin.models.ModelAdminController.*;
import com.dreamspace.shared.images.ModelDraft.*;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.*;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import java.time.OffsetDateTime;
import java.util.*;

import static com.dreamspace.admin.models.TransferData.*;
import static com.dreamspace.admin.models.ModelConfigurationValidation.bad;

/** A table is its own source of truth. There is no second, hidden copy of the configuration. */
@Component
final class TransferWorkbook {
  private static final String VERSION="MengMo AI models / 1";
  private static final Set<String> READABLE_VERSIONS=Set.of(VERSION,"DreamSpace models / 1");
  private final ObjectMapper json;

  TransferWorkbook(ObjectMapper mapper) {
    json=mapper.copy().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
        DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
        .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS);
  }

  private enum Table {
    INDEX("迁移说明",1,"文件版本","用途","凭据保护"),
    PRESETS("预设",1000,"编号","版本","类型","当前版","已归档","兼容模板","厂商","预设名称","型号映射","开放参数","模式和限制","计价维度"),
    MODELS("模型",1000,"模型标识","版本类型","预设编号","预设版本","启用","默认","已签价","名称","英文名称","说明","英文说明","排序","优先",
        "渠道","协议","真实型号","主站地址","超时毫秒","重试","主站密钥","主站撤销","备站地址","超时毫秒","重试","备站密钥","备站撤销",
        "参数","模式和输入","计价维度","活动开始","活动结束"),
    PRICES("单价",16000,"模型标识","版本类型","计价规格","单位","单价（点）","活动价（点）"),
    LEGACY("旧版图片配置",200,"版本类型","默认","内部编码","厂商编码","厂商名称","厂商协议","模型名称","实际型号","支持参考图","启用",
        "主站名称","主站协议","主站地址","主站密钥","主站超时","主站重试","主站撤销",
        "备站名称","备站协议","备站地址","备站密钥","备站超时","备站重试","备站撤销"),
    TAGS("标签分析",300,"显示名称","内部编码","厂商编码","厂商名称","实际型号","协议","地址","密钥","超时毫秒","重试","启用"),
    TARIFF("系统图片资费",1,"2K 单价","4K 单价","2K 活动价","4K 活动价","活动开始","活动结束");
    final String title;
    final int limit;
    final String[] columns;
    Table(String title,int limit,String... columns){ this.title=title; this.limit=limit; this.columns=columns; }
  }

  byte[] write(TransferData data,String password) {
    try(var book=new XSSFWorkbook()) {
      var head=book.createCellStyle();
      head.setFillForegroundColor(IndexedColors.DARK_TEAL.index);
      head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
      var font=book.createFont();
      font.setBold(true);
      font.setColor(IndexedColors.WHITE.index);
      head.setFont(font);
      for(var type:Table.values()) {
        var sheet=book.createSheet(type.title);
        sheet.createFreezePane(1,1);
        var header=sheet.createRow(0);
        header.setHeightInPoints(24);
        for(int i=0;i<type.columns.length;i++) {
          var col=header.createCell(i);
          col.setCellStyle(head);
          col.setCellValue(type.columns[i]);
          sheet.setColumnWidth(i,256*(type==Table.INDEX ? 46 : type.columns[i].matches(".*(标识|地址|型号|规格|名称|参数|模式|说明|活动开始|活动结束).*") ? 32 : 17));
        }
      }
      add(book,Table.INDEX,VERSION,"请通过管理端导入，检查并确认后生效。","本文件含节点密钥，请妥善保管文件及打开密码。");
      for(var row:data.templates()) {
        var p=row.parameters();
        add(book,Table.PRESETS,row.code(),row.version(),row.media(),row.current(),row.archived(),
            p==null?null:p.template(),p==null?null:p.provider(),p==null?null:p.name(),
            p==null?null:p.models(),p==null?null:p.fields(),p==null?null:p.modes(),p==null?null:p.dimensions());
      }
      for(var row:data.models()) {
        var c=row.config();var p=row.pricing();var b=c.backup();
        add(book,Table.MODELS,row.id(),row.stage(),row.code(),row.presetVersion(),row.enabled(),row.preferred(),row.approved(),
            c.name(),c.englishName(),c.description(),c.englishDescription(),c.sortOrder(),c.preferred(),c.provider(),c.protocol(),c.modelId(),
            c.primary().url(),c.primary().timeoutMs(),c.primary().maxRetries(),row.primary(),row.primaryRevoked(),
            b==null?null:b.url(),b==null?null:b.timeoutMs(),b==null?null:b.maxRetries(),row.backup(),row.backupRevoked(),
            c.fields(),c.modes(),p.dimensions(),p.promoStart(),p.promoEnd());
        for(var v:p.rows())add(book,Table.PRICES,row.id(),row.stage(),v.spec(),v.unit(),v.points(),v.promo());
      }
      for(var row:data.legacy()){
        var c=row.config();var p=c.primary();var b=c.backup();
        add(book,Table.LEGACY,row.stage(),row.preferred(),c.code(),c.provider().code(),c.provider().name(),c.provider().protocol(),
            c.displayName(),c.providerModelId(),c.referenceImage(),c.enabled(),
            p.nodeName(),p.protocol(),p.baseUrl(),p.apiKey(),p.timeoutMs(),p.maxRetries(),row.primaryRevoked(),
            b==null?null:b.nodeName(),b==null?null:b.protocol(),b==null?null:b.baseUrl(),b==null?null:b.apiKey(),
            b==null?null:b.timeoutMs(),b==null?null:b.maxRetries(),row.backupRevoked());
      }
      for(var t:data.tags())add(book,Table.TAGS,t.displayName(),t.modelCode(),t.providerCode(),t.providerName(),t.providerModelId(),
          t.protocol(),t.baseUrl(),t.apiKey(),t.timeoutMs(),t.maxRetries(),t.enabled());
      var tariff=data.tariff();
      add(book,Table.TARIFF,tariff.standard2k(),tariff.standard4k(),tariff.promo2k(),tariff.promo4k(),tariff.startsAt(),tariff.endsAt());
      return EncryptedWorkbook.write(book,password);
    } catch(ResponseStatusException failure) { throw failure; }
      catch(Exception failure) { throw bad("无法导出完整配置，请检查各模型的版本和节点"); }
  }

  private void add(XSSFWorkbook book,Table type,Object... values) throws Exception {
    var sheet=book.getSheet(type.title);
    if(sheet.getLastRowNum()>=type.limit || values.length!=type.columns.length)
      throw bad(type.title+"：超出表格范围，未导出不完整文件");
    var row=sheet.createRow(sheet.getLastRowNum()+1);
    for(int i=0;i<values.length;i++) {
      Object v=values[i];
      String text=v instanceof Collection || v instanceof Map ? json.writeValueAsString(v)
          :v instanceof Boolean b ? (b?"是":"否") : Objects.toString(v,"");
      if(text.length()>32767)throw fieldError(type,row.getRowNum(),i);
      row.createCell(i,CellType.STRING).setCellValue(text);
    }
  }

  static ResponseStatusException fieldError(Table t,int row,int col) {
    return bad(t.title+" 第 "+(row+1)+" 行 · "+t.columns[col]+"：格式或内容无效");
  }

  private final class Cells {
    private final Row row;
    private final Table table;
    Cells(Table table,Row row){
      this.row=row; this.table=table;
      if(row==null || row.getLastCellNum()!=table.columns.length)
        throw bad(table.title+"：存在空行、缺列或多余列");
    }
    ResponseStatusException invalid(int i){return fieldError(table,row.getRowNum(),i);}
    String s(int i) {
      var cell=row.getCell(i);
      if(cell==null || cell.getCellType()==CellType.BLANK)return "";
      if(cell.getCellType()!=CellType.STRING)throw invalid(i);
      return cell.getStringCellValue();
    }
    String key(int i) {return s(i).isEmpty()?null:s(i);}
    boolean flag(int i) {return switch(s(i)){case "是" -> true; case "否" -> false; default -> throw invalid(i);};}
    int n(int i) {
      try{return Integer.parseInt(s(i));}catch(NumberFormatException e){throw invalid(i);}
    }
    Integer optional(int i) {return s(i).isEmpty()?null:n(i);}
    UUID id(int i) {
      try{return UUID.fromString(s(i));}catch(IllegalArgumentException e){throw invalid(i);}
    }
    OffsetDateTime time(int i){
      try{return s(i).isEmpty()?null:OffsetDateTime.parse(s(i));}
      catch(Exception e){throw invalid(i);}
    }
    <T> T decode(int i,TypeReference<T> type) {
      try{return Objects.requireNonNull(json.readValue(s(i),type));}catch(Exception e){throw invalid(i);}
    }
    boolean absent(int start,int end){
      for(int i=start;i<=end;i++)if(!s(i).isEmpty())return false;
      return true;
    }
    NodeRequest legacyNode(int i){return new NodeRequest(s(i),s(i+1),s(i+2),key(i+3),n(i+4),n(i+5));}
    String stage(int i){
      if(!Set.of("发布","草稿").contains(s(i)))throw invalid(i);
      return s(i);
    }
  }

  private List<Cells> rows(XSSFWorkbook book,Table t) {
    Sheet sheet=book.getSheetAt(t.ordinal());
    if(!t.title.equals(sheet.getSheetName()) || sheet.getLastRowNum()<0 || sheet.getLastRowNum()>t.limit
        || t.limit==1 && sheet.getLastRowNum()!=1 || sheet.getNumMergedRegions()>0)
      throw bad("请检查工作表顺序、名称、行数及合并单元格："+t.title);
    var header=new Cells(t,sheet.getRow(0));
    for(int i=0;i<t.columns.length;i++)if(!t.columns[i].equals(header.s(i)))throw header.invalid(i);
    var rows=new ArrayList<Cells>();
    for(int n=1;n<=sheet.getLastRowNum();n++) rows.add(new Cells(t,sheet.getRow(n)));
    return rows;
  }

  TransferData read(byte[] input,String password) {
    try(var book=EncryptedWorkbook.open(input,password)) {
      if(book.getNumberOfSheets()!=Table.values().length || !READABLE_VERSIONS.contains(rows(book,Table.INDEX).getFirst().s(0)))
        throw bad("不支持的模型工作簿或版本，请使用本系统导出的加密表格");
      var templates=new ArrayList<Template>();
      for(var r:rows(book,Table.PRESETS)) {
        var params=r.absent(5,11)?null:new PresetRules.Parameters(r.s(5),r.s(6),r.s(7),
            r.decode(8,new TypeReference<>(){}),r.decode(9,new TypeReference<>(){}),
            r.decode(10,new TypeReference<>(){}),r.decode(11,new TypeReference<>(){}));
        templates.add(new Template(r.s(0),r.n(1),r.s(2),r.flag(3),r.flag(4),params));
      }
      var prices=new HashMap<String,List<Price>>();
      for(var r:rows(book,Table.PRICES)) {
        var values=prices.computeIfAbsent(r.id(0)+r.stage(1),k->new ArrayList<>());
        if(values.size()>=2048 || values.stream().anyMatch(v->v.spec().equals(r.s(2)))) throw r.invalid(2);
        if(r.n(4)<1 || r.n(4)>1_000_000) throw r.invalid(4);
        values.add(new Price(r.s(2),r.s(3),r.n(4),r.optional(5)));
      }
      var models=new ArrayList<Model>();
      for(var r:rows(book,Table.MODELS)) {
        var config=new Config(r.s(7),r.s(8),r.s(9),r.s(10),r.n(11),r.flag(12),r.s(13),r.s(14),r.s(15),
            new Node(r.s(16),r.n(17),r.n(18)),r.absent(21,24)?null:new Node(r.s(21),r.n(22),r.n(23)),
            r.decode(26,new TypeReference<>(){}),r.decode(27,new TypeReference<>(){}));
        var values=prices.remove(r.id(0)+r.stage(1));
        var pricing=new Pricing(r.decode(28,new TypeReference<>(){}),values==null?List.of():values,r.time(29),r.time(30));
        models.add(new Model(r.id(0),r.stage(1),r.s(2),r.n(3),r.flag(4),r.flag(5),r.flag(6),
            config,pricing,r.key(19),r.key(24),r.flag(20),r.flag(25)));
      }
      if(!prices.isEmpty())throw bad("单价 · 模型标识或版本类型没有对应配置");
      var legacy=new ArrayList<Legacy>();
      for(var r:rows(book,Table.LEGACY)) {
        var config=new ConfigurationRequest(r.s(2),new ProviderRequest(r.s(3),r.s(4),r.s(5)),r.s(6),r.s(7),
            r.flag(8),r.flag(9),r.legacyNode(10),r.absent(17,22)?null:r.legacyNode(17));
        legacy.add(new Legacy(r.stage(0),r.flag(1),config,r.flag(16),r.flag(23)));
      }
      var tags=new ArrayList<AiTagModelConfigRequest>();
      for(var r:rows(book,Table.TAGS)) tags.add(new AiTagModelConfigRequest(r.s(0),r.s(1),r.s(2),r.s(3),r.s(4),
          r.s(5),r.s(6),r.key(7),r.n(8),r.n(9),r.flag(10),null));
      var t=rows(book,Table.TARIFF).getFirst();
      return new TransferData(templates,models,legacy,tags,new Tariff(t.n(0),t.n(1),t.optional(2),t.optional(3),t.time(4),t.time(5)));
    } catch(ResponseStatusException error) {throw error;}
      catch(Exception invalid) {throw bad("无法读取配置表，请检查文件及字段格式");}
  }
}
