package com.dreamspace.user.generation;

import com.dreamspace.shared.images.DraftPricing;
import com.dreamspace.shared.images.Gpt26Parameters;
import com.dreamspace.shared.images.GptImage2Parameters;
import com.dreamspace.shared.images.ImageCatalog;
import com.dreamspace.shared.images.ModelDraft;
import com.dreamspace.shared.images.ImageProfile;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import static com.dreamspace.user.generation.GenerationTaskService.*;

/** Public capabilities, expiring authorizations and admission share the same tariff and input resolver. */
@Service
public class ImageQuoteService {
  private static final Duration LIFE = Duration.ofMinutes(5);
  private static final long RATE_SECONDS = 60;
  private static final DefaultRedisScript<Long> RATE = new DefaultRedisScript<>("""
      local n = redis.call('incr',KEYS[1])
      if n == 1 then redis.call('expire',KEYS[1],ARGV[1]) end
      return n
      """,Long.class);

  private final ImageCatalog catalog;
  private final JdbcTemplate jdbc;
  private final ObjectMapper json;
  private final StringRedisTemplate redis;
  private final ImagePricingService pricing;
  private final Clock clock;

  @Autowired
  public ImageQuoteService(JdbcTemplate jdbc,ObjectMapper json,StringRedisTemplate redis,ImagePricingService pricing) {
    this(jdbc,json,redis,pricing,Clock.systemUTC());
  }

  ImageQuoteService(JdbcTemplate jdbc,ObjectMapper json,StringRedisTemplate redis,ImagePricingService pricing,Clock clock) {
    this.catalog=new ImageCatalog(jdbc,json);
    this.jdbc=jdbc; this.json=json; this.redis=redis; this.pricing=pricing; this.clock=clock;
  }

  public record ReferenceLimits(int min,int max,List<String> formats,int maxBytes,long maxPixels,
                                Integer maxSide,Integer maxAspectRatio,int maxTotalBytes) {}
  public record Mode(String id,List<String> aspectRatios,List<String> resolutions,List<Integer> imageCounts,
                     List<String> qualities,List<String> outputFormats,List<String> backgrounds,
                     List<String> compressionFormats,ReferenceLimits reference,String execution) {}
  public record Model(UUID id,String version,String name,String englishName,String description,String englishDescription,
                      List<String> modes,int maxReferences,int startingPoints,boolean defaultModel,
                      @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                      Integer maxPromptLength) {}
  public record Models(long revision,UUID defaultId,List<Model> items,int total) {}
  public record Options(Model model,List<Mode> modes) {}

  @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
  public Models models(String search,int offset,int limit) {
    String term=search==null?"":search.strip();
    if (offset<0 || limit<1 || limit>50 || term.length()>100) throw new InvalidTaskException();
    var directory=catalog.directory(false);
    var now=clock.instant();
    var system=pricing.current();
    UUID defaultId=directory.defaultId();
    var matches=catalog.page(term,defaultId,offset,limit);
    return new Models(directory.revision(),defaultId,matches.items().stream()
        .map(offer->model(offer,defaultId,system,now)).toList(),matches.total());
  }

  @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
  public Options options(UUID id) {
    var offer=require(id,null,false);
    return new Options(model(offer,catalog.directory(false).defaultId(),pricing.current(),clock.instant()),modes(offer));
  }

  ImageCatalog.Offer require(UUID id,String token,boolean lock) {
    var offer=id==null?null:catalog.find(id,lock).filter(ImageCatalog.Offer::available).orElse(null);
    if (offer==null) throw new SelectionChangedException("MODEL_UNAVAILABLE","此图片模型暂不可用，请选择其他模型");
    if (token!=null && !offer.token().equals(token)) throw new SelectionChangedException("MODEL_CHANGED","模型配置已更新，请查看新参数和价格");
    return offer;
  }

  public ImageCatalog.Offer legacy(boolean lock) {
    UUID id=catalog.directory(false).legacyId();
    return id==null?null:catalog.find(id,lock).filter(o->o.legacy()&&o.available()).orElse(null);
  }

  ImageCatalog.Offer requireUpload(UUID modelId,String token,String mode) {
    if (modelId==null || !validToken(token) || !"reference".equals(mode)) throw new InvalidTaskException("请选择支持参考图的图片模型和模式");
    var offer=require(modelId,token,false);
    if (!offer.reference() || !offer.supports(mode)) throw new GenerationOptionsService.ReferenceImageUnavailableException();
    return offer;
  }

  private static Model model(ImageCatalog.Offer offer,UUID defaultId,ImagePricingService.Pricing system,Instant now) {
    var c=offer.config();
    int minimum=offer.legacy()?Math.min(system.points2k(),system.points4k()):offer.prices().rows().stream()
        .mapToInt(row->row.promo()!=null && com.dreamspace.shared.credits.PricingWindow.active(offer.prices().promoStart(),offer.prices().promoEnd(),now)
            ?row.promo():row.points()).min().orElseThrow();
    return new Model(offer.id(),offer.token(),offer.name(),c==null?null:c.englishName(),c==null?null:c.description(),
        c==null?null:c.englishDescription(),modes(offer).stream().map(Mode::id).toList(),offer.maxReferences(),minimum,
        offer.id().equals(defaultId),offer.maxPromptLength());
  }

  private static List<Mode> modes(ImageCatalog.Offer offer) {
    if (offer.legacy()) {
      var result=new ArrayList<Mode>();
      result.add(gptMode("text",null));
      if (offer.reference()) result.add(gptMode("reference",limits(offer)));
      return List.copyOf(result);
    }
    return offer.config().modes().stream().map(choice->{
      Map<String,List<String>> fields=new HashMap<>(offer.config().fields());
      fields.putAll(choice.fields());
      return new Mode(choice.id(),fields.get("ratio"),fields.get("resolution"),fields.get("count").stream().map(Integer::valueOf).toList(),
          offer.profile().qualities(fields),offer.profile().formats(fields),List.of(),List.of(),
          "reference".equals(choice.id())?limits(offer):null,offer.profile().sequential()?"sequential":"batch");
    }).toList();
  }

  private static Mode gptMode(String id,ReferenceLimits reference) {
    return new Mode(id,GptImage2Parameters.ASPECT_RATIOS,GptImage2Parameters.RESOLUTIONS,GptImage2Parameters.IMAGE_COUNTS,
        GptImage2Parameters.QUALITIES,GptImage2Parameters.OUTPUT_FORMATS,GptImage2Parameters.BACKGROUNDS,List.of("jpeg","webp"),reference,"batch");
  }

  private static ReferenceLimits limits(ImageCatalog.Offer offer) {
    boolean constrained=!offer.legacy() && offer.profile()==ImageProfile.QWEN;
    return new ReferenceLimits(1,offer.maxReferences(),offer.formats(),offer.maxBytes(),GptImage2Parameters.MAX_REFERENCE_PIXELS,
        constrained?8000:null,constrained?10:null,offer.totalBytes());
  }

  public record Input(UUID modelId,String modelVersion,String mode,String prompt,String aspectRatio,String resolution,
                      int imageCount,String referenceObjectKey,String quality,String outputFormat,Integer outputCompression,String background,
                      @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                      List<String> referenceObjectKeys) {
    List<String> references() { return referenceList(referenceObjectKey,referenceObjectKeys); }
    @Override public String toString() { return "ImageQuoteInput[modelId="+modelId+"]"; }
  }
  public record Price(String mode,String source,String revision,String spec,int points,int count,long total,boolean promotion) {}
  public record Quote(UUID quoteId,Instant expiresAt,String modelVersion,String aspectRatio,String resolution,ImageParameters imageParameters,
                      Price price,boolean ratioFromPrompt,String ratioNotice,List<String> missing,
                      String selectedAspectRatio,String ratioSource,int referenceCount) {}
  record Terms(String ratio,String resolution,ImageParameters parameters,Price price,Instant expiresAt,List<String> missing,PromptAspectRatio.Decision ratioDecision) {}
  private record Ticket(UUID modelId,String modelVersion,String inputDigest,Price price,long expiresAtMs,
                        String effectiveRatio,String size) {}
  record Admission(ImageCatalog.Offer offer,Terms terms) {}

  public Quote quote(UUID user,Input input) {
    validate(input);
    if (rate(user)>150) throw new RateLimitExceededException(RATE_SECONDS);
    var offer=requireSelection(input,false);
    var terms=resolve(offer,user,input,false);
    UUID id=null;
    if (terms.missing().isEmpty()) {
      var ttl=Duration.between(clock.instant(),terms.expiresAt());
      if (ttl.isZero() || ttl.isNegative()) throw new PricingChangedException();
      id=UUID.randomUUID();
      var ticket=new Ticket(offer.id(),offer.token(),digest(input),terms.price(),terms.expiresAt().toEpochMilli(),
          terms.ratio(),terms.parameters().size());
      try { redis.opsForValue().set(key(user,id),json.writeValueAsString(ticket),ttl); }
      catch (DataAccessException unavailable) { throw new QuoteUnavailableException(); }
      catch (com.fasterxml.jackson.core.JsonProcessingException invalid) { throw new IllegalStateException("Unable to encode image quote",invalid); }
    }
    return new Quote(id,terms.expiresAt(),offer.token(),terms.ratio(),terms.resolution(),terms.parameters(),terms.price(),
        terms.ratioDecision().fromPrompt(),terms.ratioDecision().notice(),terms.missing(),input.aspectRatio(),
        ratioSource(input,terms.ratioDecision()),input.references().size());
  }

  private static String ratioSource(Input input,PromptAspectRatio.Decision decision) {
    if (decision.fromPrompt()) return "prompt";
    if (!Gpt26Parameters.AUTO.equals(input.aspectRatio())) return "selection";
    return "model";
  }

  Admission accept(UUID user,Input input,UUID quoteId) {
    validate(input);
    var offer=requireSelection(input,true);
    Ticket ticket;
    try {
      String value=redis.opsForValue().get(key(user,quoteId));
      ticket=value==null?null:json.readValue(value,Ticket.class);
    } catch (DataAccessException unavailable) { throw new QuoteUnavailableException(); }
      catch (com.fasterxml.jackson.core.JsonProcessingException invalid) { throw new QuoteUnavailableException(); }
    if (ticket==null || clock.millis()>=ticket.expiresAtMs()) throw new SelectionChangedException("QUOTE_EXPIRED","报价已过期，请确认新的预计点数");
    if (!offer.id().equals(ticket.modelId()) || !offer.token().equals(ticket.modelVersion()) || !digest(input).equals(ticket.inputDigest()))
      throw new SelectionChangedException("QUOTE_MISMATCH","生成参数已变化，请重新确认预计点数");
    var terms=resolve(offer,user,input,true);
    if (!terms.missing().isEmpty()) throw new InvalidTaskException("请补全生成所需的内容和参考图");
    // Only V60 single-key quotes can predate the resolved size snapshot.
    boolean legacyTicket=ticket.effectiveRatio()==null && ticket.size()==null
        && input.referenceObjectKeys()==null && (offer.legacy() || offer.profile()==ImageProfile.QWEN);
    if (!legacyTicket && (!terms.ratio().equals(ticket.effectiveRatio()) || !terms.parameters().size().equals(ticket.size())))
      throw new SelectionChangedException("QUOTE_MISMATCH","画幅或尺寸已变化，请重新确认");
    if (!terms.price().equals(ticket.price())) throw new PricingChangedException();
    return new Admission(offer,terms);
  }

  private ImageCatalog.Offer requireSelection(Input input,boolean lock) {
    var offer=require(input.modelId(),input.modelVersion(),lock);
    String prompt=input.prompt();
    int limit=offer.maxPromptLength();
    // The global UTF-16 bound is checked at the edge. Count supplementary characters once for model limits.
    if (prompt!=null && prompt.length()>limit && prompt.codePointCount(0,prompt.length())>limit)
      throw new PromptTooLongException(limit);
    return offer;
  }

  private Terms resolve(ImageCatalog.Offer offer,UUID user,Input input,boolean lockTariff) {
    Mode mode=modes(offer).stream().filter(item->item.id().equals(input.mode())).findFirst()
        .orElseThrow(()->new InvalidTaskException("当前模型不支持此生成模式"));
    if (!mode.aspectRatios().contains(input.aspectRatio()) || !mode.resolutions().contains(input.resolution()) || !mode.imageCounts().contains(input.imageCount()))
      throw new InvalidTaskException("当前模型不支持此画幅、分辨率或生成张数");
    var missing=new ArrayList<String>();
    String prompt=Objects.toString(input.prompt(),"");
    if (prompt.isBlank()) missing.add("prompt");
    var refs=input.references();
    if (mode.reference()==null && !refs.isEmpty()) throw new InvalidTaskException("此模式不能使用参考图");
    if (refs.size()>offer.maxReferences()) throw new InvalidTaskException("此模型最多支持 "+offer.maxReferences()+" 张参考图");
    if (refs.isEmpty() && mode.reference()!=null) missing.add("reference");
    verifyReferences(user,refs,offer,lockTariff);
    var ratioDecision=PromptAspectRatio.decide(prompt,input.aspectRatio(),mode.aspectRatios(),input.aspectRatio());
    String ratio=ratioDecision.ratio();
    Instant now=clock.instant();
    if (offer.legacy()) {
      GptImage2Parameters.Parameters normalized;
      try { normalized=GptImage2Parameters.normalize(ratio,input.resolution(),input.quality(),input.outputFormat(),input.outputCompression(),input.background()); }
      catch (IllegalArgumentException invalid) { throw new InvalidTaskException(invalid.getMessage()); }
      var tariff=lockTariff?pricing.currentForTask():pricing.current();
      var price=systemPrice(tariff,input.mode(),input.resolution(),input.imageCount());
      return new Terms(ratio,input.resolution(),new ImageParameters(normalized.size(),normalized.quality(),normalized.outputFormat(),normalized.outputCompression(),normalized.background()),
          price,deadline(now,tariff.promotionStartsAt(),tariff.promotionEndsAt()),List.copyOf(missing),ratioDecision);
    }
    if (input.outputCompression()!=null || input.background()!=null)
      throw new InvalidTaskException("当前模型不支持压缩或背景设置");
    var profile=offer.profile();
    ImageProfile.Output output;
    try { output=profile.output(offer.config().fields(),input.quality(),input.outputFormat()); }
    catch (IllegalArgumentException invalid) { throw new InvalidTaskException(invalid.getMessage()); }
    var tariff=offer.prices();
    var config=offer.config();
    var matrix=DraftPricing.validate(false,config,tariff);
    if (matrix.missing()!=0) throw new GenerationOptionsService.ModelUnavailableException();
    Map<String,String> values=new HashMap<>(Map.of("ratio",ratio,"resolution",input.resolution(),"count",Integer.toString(input.imageCount())));
    values.putAll(output.priceFields());
    // A missing required photo only gives a provisional one-photo estimate, never a ticket.
    var selection=new ModelDraft.Selection(input.mode(),values,
        mode.reference()==null?Map.of():Map.of("image",Math.max(1,refs.size())));
    var quote=DraftPricing.estimate(config,tariff,matrix,selection,now).quote();
    if (quote==null) throw new GenerationOptionsService.ModelUnavailableException();
    var price=new Price(input.mode(),"independent",String.valueOf(offer.draftVersion()),quote.spec(),quote.points(),quote.count(),quote.total(),quote.promotional());
    boolean resolvesRatio=profile!=ImageProfile.QWEN;
    if (Gpt26Parameters.AUTO.equals(ratio) && profile.needsRatio(input.resolution())) missing.add("ratio");
    var parameters=new ImageParameters(profile.size(ratio,input.resolution()),output.quality(),output.format(),null,null,
        resolvesRatio?input.aspectRatio():null,resolvesRatio?ratioSource(input,ratioDecision):null);
    return new Terms(ratio,input.resolution(),parameters,price,deadline(now,tariff.promoStart(),tariff.promoEnd()),List.copyOf(missing),ratioDecision);
  }

  static Price systemPrice(ImagePricingService.Pricing tariff,String mode,String resolution,int count) {
    int points=tariff==null?1:tariff.pointsFor(resolution);
    return new Price(mode,"system",tariff==null?"0":tariff.version(),"resolution="+resolution,points,count,(long)points*count,tariff!=null&&tariff.promotionActive());
  }

  static List<String> referenceList(String key,List<String> keys) {
    if (keys==null) return key==null || key.isBlank()?List.of():List.of(key);
    if (key!=null || keys.size()>14 || new HashSet<>(keys).size()!=keys.size()
        || keys.stream().anyMatch(v->v==null || !validReferenceKey(v)))
      throw new InvalidTaskException("请检查参考图数量、标识和重复项");
    return List.copyOf(keys);
  }

  private record Dimensions(int width,int height) {}
  private Dimensions verifyReferences(UUID user,List<String> refs,ImageCatalog.Offer offer,boolean lock) {
    if (refs.isEmpty()) return new Dimensions(0,0);
    // Deterministic lock order prevents two requests with opposite display orders from deadlocking.
    var rows=jdbc.queryForList("""
        select reference_key,content_type,pixel_width,pixel_height,byte_size from generation_reference_uploads
        where user_id=? and reference_key=any(?::varchar[]) and deleted_at is null
          and (expires_at is null or expires_at>now()) order by id
        """+(lock?" for update":""),user,refs.toArray(String[]::new));
    if (rows.size()!=refs.size()) throw new ReferenceSelectionException(true);
    long bytes=0;
    Dimensions first=null;
    for (var row:rows) {
      long size=((Number)row.get("byte_size")).longValue();
      int width=(int)row.get("pixel_width"),height=(int)row.get("pixel_height");
      if (!offer.allowsFile((String)row.get("content_type"),width,height,size)) throw new ReferenceSelectionException(false);
      bytes+=size;
      if (refs.getFirst().equals(row.get("reference_key"))) first=new Dimensions(width,height);
    }
    if (bytes>offer.totalBytes()) throw new InvalidTaskException("参考图合计超过 "+(offer.totalBytes()/1_000_000)+" MB");
    return Objects.requireNonNull(first);
  }

  public static final class ReferenceSelectionException extends RuntimeException {
    private final boolean missing;
    public ReferenceSelectionException(boolean missing) {
      super(missing ? "参考图不存在、已过期或无权访问" : "参考图的格式、大小或尺寸不符合此模型要求");
      this.missing=missing;
    }
    public boolean missing() { return missing; }
  }

  long rate(UUID user) {
    try {
      Long result=redis.execute(RATE,List.of("dreamspace:rate:image-quote:"+user),Long.toString(RATE_SECONDS));
      if (result==null) throw new QuoteUnavailableException();
      return result;
    } catch (DataAccessException unavailable) { throw new QuoteUnavailableException(); }
  }

  String digest(Object input) {
    try { return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(input))); }
    catch (Exception invalid) { throw new IllegalStateException("Unable to fingerprint quote inputs",invalid); }
  }

  private static String key(UUID user,UUID id) { return "dreamspace:image-quote:"+user+":"+id; }

  static Instant deadline(Instant now,OffsetDateTime start,OffsetDateTime end) {
    Instant expires=now.plus(LIFE);
    for (OffsetDateTime boundary:new OffsetDateTime[]{start,end})
      if (boundary!=null && boundary.toInstant().isAfter(now) && boundary.toInstant().isBefore(expires)) expires=boundary.toInstant();
    return expires;
  }

  static boolean validToken(String token) { return token!=null && token.matches("[1-9][0-9]{0,9}:[1-9][0-9]{0,18}"); }

  private static void validate(Input input) {
    if (input==null || input.modelId()==null || !validToken(input.modelVersion()) || !Set.of("text","reference").contains(Objects.toString(input.mode(),""))
        || input.aspectRatio()==null || input.aspectRatio().length()>10 || input.resolution()==null || input.resolution().length()>4
        || input.imageCount()<1 || input.imageCount()>8 || input.referenceObjectKey()!=null && !validReferenceKey(input.referenceObjectKey()))
      throw new InvalidTaskException();
    if (input.prompt()!=null && input.prompt().length()>MAX_PROMPT_LENGTH) throw new PromptTooLongException();
  }

  public static class SelectionChangedException extends RuntimeException {
    private final String code;
    SelectionChangedException(String code,String message) { super(message); this.code=code; }
    public String code() { return code; }
  }
  public static class QuoteUnavailableException extends RuntimeException {}
}
