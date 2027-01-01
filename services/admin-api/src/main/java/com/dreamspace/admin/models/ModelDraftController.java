package com.dreamspace.admin.models;

import com.dreamspace.shared.security.CredentialCipher;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.type.LogicalType;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import static com.dreamspace.admin.models.ModelConfigurationValidation.*;
import com.dreamspace.shared.images.DraftPricing;
import static com.dreamspace.shared.images.ModelDraft.*;

@RestController
@RequestMapping("/api/admin/models")
public class ModelDraftController {
  // Use the model-safe error envelope before the catch-all authentication advice.
  @RestControllerAdvice(assignableTypes=ModelDraftController.class)
  @Order(Ordered.HIGHEST_PRECEDENCE)
  static class DraftErrors extends ModelAdminErrorHandler {}

  private static final String PERMISSIONS = "dreamspace.admin.permissions";
  private static final String ACTOR = "dreamspace.admin.employeeNo";
  private final DraftStore store;
  private final ObjectMapper strict;
  private final CredentialCipher cipher;

  public ModelDraftController(DraftStore store, ObjectMapper json,
      @Value("${dream-space.admin.credential-encryption-key:}") String activeKey,
      @Value("${dream-space.admin.credential-encryption-key-previous:}") String previousKeys) {
    this.store = store;
    cipher = new CredentialCipher(activeKey,previousKeys);
    strict = json.copy().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
        DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT,DeserializationFeature.READ_UNKNOWN_ENUM_VALUES_AS_NULL)
        .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS);
    for (var shape : List.of(CoercionInputShape.Float,CoercionInputShape.Integer,CoercionInputShape.Boolean))
      strict.coercionConfigFor(LogicalType.Textual).setCoercion(shape,CoercionAction.Fail);
  }

  @GetMapping("/presets")
  public List<Preset> presets(@RequestAttribute(PERMISSIONS) Set<String> permissions) {
    requireRead(permissions);
    return store.presets();
  }

  @GetMapping("/presets/templates")
  public List<Preset> templates(@RequestAttribute(PERMISSIONS) Set<String> permissions) {
    requireRead(permissions);
    return store.templates();
  }

  @GetMapping("/presets/archived")
  public List<Preset> archived(@RequestAttribute(PERMISSIONS) Set<String> permissions) {
    requireRead(permissions);
    return store.presets(true);
  }

  @PostMapping("/presets")
  @Transactional
  public PresetRules.Receipt manage(@RequestAttribute(PERMISSIONS) Set<String> permissions,
      @RequestAttribute(ACTOR) String actor,@RequestBody byte[] body) {
    requireRead(permissions);
    if (!permissions.contains("models.write")) throw denied();
    if (body.length>131072) throw bad("预设内容过大");
    return store.manage(parse(body,PresetRules.Operation.class),actor,digest(null,false,body));
  }

  @GetMapping("/drafts")
  public Page<Summary> list(@RequestAttribute(PERMISSIONS) Set<String> permissions,
      @RequestParam String media, @RequestParam(defaultValue="") String q, @RequestParam(defaultValue="all") String status,
      @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="10") int size) {
    requireRead(permissions);
    if (!Set.of("image","video").contains(media) || q.length()>128) throw bad("请检查模型类型和搜索条件");
    boolean prices = permissions.contains("system_settings.read");
    if (!prices && (status.equals("valid") || status.equals("unpriced"))) throw denied();
    return store.list(media,q.strip(),status,prices,offset(page,size),size);
  }

  @GetMapping("/drafts/history")
  public Page<Change> history(@RequestAttribute(PERMISSIONS) Set<String> permissions,
      @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="10") int size) {
    requireRead(permissions);
    return store.history(offset(page,size),size,permissions.contains("system_settings.read"));
  }

  @GetMapping("/drafts/{id}")
  @Transactional(readOnly=true)
  public Document get(@RequestAttribute(PERMISSIONS) Set<String> permissions, @PathVariable UUID id) {
    requireRead(permissions);
    return store.get(id,false,permissions.contains("system_settings.read"));
  }

  @PostMapping("/drafts")
  @Transactional
  public Saved create(@RequestAttribute(PERMISSIONS) Set<String> permissions, @RequestAttribute(ACTOR) String actor,
      @RequestBody byte[] body) {
    return save(null,permissions,actor,body,false);
  }

  @PutMapping("/drafts/{id}")
  @Transactional
  public Saved update(@RequestAttribute(PERMISSIONS) Set<String> permissions, @RequestAttribute(ACTOR) String actor,
      @PathVariable UUID id, @RequestBody byte[] body) {
    return save(id,permissions,actor,body,false);
  }

  @PutMapping("/drafts/{id}/pricing")
  @Transactional
  public Saved price(@RequestAttribute(PERMISSIONS) Set<String> permissions, @RequestAttribute(ACTOR) String actor,
      @PathVariable UUID id, @RequestBody byte[] body) {
    return save(id,permissions,actor,body,true);
  }

  private Saved save(UUID id, Set<String> permissions, String actor, byte[] body, boolean priceOnly) {
    requireRead(permissions);
    Save r = parse(body,Save.class);
    if (r.requestId()==null) throw bad("缺少保存标识");
    if (priceOnly) {
      if (r.pricing()==null || r.config()!=null || r.primaryKey()!=null || r.backupKey()!=null) throw denied();
    } else if (!permissions.contains("models.write")) throw denied();
    if (r.pricing()!=null && !canPrice(permissions)) throw denied();

    String digest = digest(id,priceOnly,body);
    var replay = store.replay(actor,r.requestId(),digest);
    if (replay.isPresent()) return replay.get();
    Document old = id==null ? null : store.get(id,true,true);
    Preset preset = resolve(old,r.expectedVersion(),r.presetCode(),r.presetVersion(),true);
    Config c = priceOnly ? old.config() : r.config();
    String primary = apiKey(r.primaryKey()), backup = apiKey(r.backupKey());
    Keys keys = checkedKeys(old,c,primary!=null,backup!=null);
    var missing = DraftRules.validate(preset,c,keys);
    DraftRules.checkKeys(preset,old,c,keys);
    Pricing prices = resolvePricing(old,preset,c,r.pricing());
    DraftPricing.Matrix matrix = DraftPricing.validate(preset,c,prices);
    List<String> changes = DraftRules.changes(old,c,prices,primary!=null,backup!=null);
    Document doc = new Document(id==null ? UUID.randomUUID() : id,r.expectedVersion()+1,preset,c,keys,prices);
    return store.append(doc,matrix,missing,changes,actor,r.requestId(),digest,encrypt(primary),encrypt(backup),r.pricing()!=null);
  }

  @PostMapping("/drafts/preview")
  @Transactional(readOnly=true)
  public Assessment preview(@RequestAttribute(PERMISSIONS) Set<String> permissions, @RequestBody byte[] body) {
    requireRead(permissions);
    Preview r = parse(body,Preview.class);
    if (r.pricing()!=null && !canPrice(permissions)) throw denied();
    if (!permissions.contains("models.write") && (r.newPrimary() || r.newBackup()
        || r.id()!=null && r.config()!=null)) throw denied();
    boolean visible = permissions.contains("system_settings.read");
    Document old = r.id()==null ? null : store.get(r.id(),false,true);
    Preset preset = resolve(old,r.expectedVersion(),r.presetCode(),r.presetVersion(),false);
    Config c = r.config()==null && old!=null ? old.config() : r.config();
    Keys keys = checkedKeys(old,c,r.newPrimary(),r.newBackup());
    List<String> missing = DraftRules.validate(preset,c,keys);
    Pricing prices = resolvePricing(old,preset,c,r.pricing());
    DraftPricing.Matrix matrix = DraftPricing.validate(preset,c,prices);
    var estimate = DraftPricing.estimate(c,prices,matrix,r.selection(),Instant.now());
    var changes = DraftRules.changes(old,c,prices,r.newPrimary(),r.newBackup());
    return new Assessment(missing,visible?matrix.missing():null,visible?matrix.specs().size():null,
        DraftStore.visible(changes,visible),visible?estimate.quote():null,visible?estimate.spec():null,estimate.missingInputs());
  }

  private static Keys checkedKeys(Document old, Config c, boolean primary, boolean backup) {
    if (c==null || c.primary()==null) throw bad("缺少模型配置或主节点");
    return DraftRules.keys(old,c,primary,backup);
  }

  private Preset resolve(Document old, int expected, String code, int version,boolean lock) {
    if (expected != (old==null ? 0 : old.version())) throw DraftStore.conflict();
    if (old==null) return store.current(code,version,lock);
    if (!old.preset().code().equals(code) || old.preset().version()!=version)
      throw bad("不能替换已保存草稿的预设或版本，请从预设库新建");
    return old.preset();
  }

  private static Pricing resolvePricing(Document old, Preset preset, Config c, Pricing requested) {
    if (requested!=null) {
      if (requested.rows()==null || requested.rows().contains(null)) throw bad("价格行不能为空");
      return new Pricing(requested.dimensions(),requested.rows().stream()
          .sorted(Comparator.comparing(Price::spec,Comparator.nullsFirst(String::compareTo))).toList(),
          requested.promoStart(),requested.promoEnd());
    }
    if (old==null) return new Pricing(preset.definition().dimensions(),List.of(),null,null);
    // A model-only editor may adjust connection and display, but cannot change what an existing price buys.
    if (!old.pricing().rows().isEmpty() && (!old.config().modes().equals(c.modes())
        || !old.config().fields().equals(c.fields())))
      throw new ResponseStatusException(HttpStatus.FORBIDDEN,"修改已定价的参数范围须同时提交价格表并具备定价权限");
    return old.pricing();
  }

  private static void requireRead(Set<String> permissions) {
    if (!permissions.contains("models.read")) throw denied();
  }
  private static boolean canPrice(Set<String> permissions) {
    return permissions.containsAll(Set.of("system_settings.read","system_settings.write"));
  }
  private static ResponseStatusException denied() {
    return new ResponseStatusException(HttpStatus.FORBIDDEN,"当前工号没有对应的模型或价格权限");
  }
  private static int offset(int page,int size) {
    if (page<1 || page>1_000_000 || size<1 || size>100) throw bad("分页参数无效");
    return (page-1)*size;
  }

  private <T> T parse(byte[] body, Class<T> type) {
    if (body.length > 1_500_000) throw bad("草稿过大，请减少计价维度");
    try {
      T value = strict.readValue(body,type);
      if (value!=null) return value;
    } catch (IOException ignored) { /* Never include parser output with user-supplied keys. */ }
    throw bad("请求格式无效，请检查未知字段、重复字段、整数及日期");
  }

  private String encrypt(String key) {
    if (key==null) return null;
    try { return cipher.encrypt(key); }
    catch (IllegalStateException ex) {
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"凭据加密服务未就绪，未保存任何改动");
    }
  }

  private static String digest(UUID id, boolean priceOnly, byte[] body) {
    try {
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      md.update((id+":"+priceOnly+":").getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(md.digest(body));
    } catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
  }
}
