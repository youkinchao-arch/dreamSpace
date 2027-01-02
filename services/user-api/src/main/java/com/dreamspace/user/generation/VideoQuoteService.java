package com.dreamspace.user.generation;

import com.dreamspace.shared.images.DraftPricing;
import com.dreamspace.shared.images.ModelDraft;
import com.dreamspace.shared.storage.ObjectStorage;
import com.dreamspace.shared.video.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import static com.dreamspace.user.generation.GenerationTaskService.*;
import static com.dreamspace.user.generation.ImageQuoteService.SelectionChangedException;

/** Video capabilities, provisional estimate and locked single-clip quote use one signed price matrix. */
@Service
public class VideoQuoteService {
  public record Models(long revision,UUID defaultId,List<ImageQuoteService.Model> items,int total,boolean ready) {}
  public record Options(ImageQuoteService.Model model,List<Mode> modes) {}
  public record Mode(String id,List<String> aspectRatios,List<String> resolutions,List<Integer> durations,VideoReference reference,
                     VideoMaterials materials,boolean uploadEnabled) {}
  public record Input(String mediaType,UUID modelId,String modelVersion,String mode,String prompt,String aspectRatio,
                      String resolution,int durationSeconds,String referenceObjectKey,
                      @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
                      List<VideoMaterials.Item> materials) {
    @Override public String toString() { return "VideoInput[modelId="+modelId+"]"; }
  }
  public record Create(String mediaType,UUID modelId,String modelVersion,String mode,String prompt,String aspectRatio,
                       String resolution,int durationSeconds,String referenceObjectKey,UUID quoteId,UUID sessionId,
                       @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) Boolean privateContent,
                       @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) UUID sourceTaskId,
                       @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
                       UUID materialKey) {
    Input input(List<VideoMaterials.Item> materials) { return new Input(mediaType,modelId,modelVersion,mode,prompt,aspectRatio,resolution,durationSeconds,referenceObjectKey,materials); }
    @Override public String toString() { return "VideoTask[modelId="+modelId+"]"; }
  }
  public record Parameters(String mode,String role,int durationSeconds,String unit,int points,long total,String spec,boolean promotion,
                           @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                           VideoMaterials.Counts materials) {}
  public record Quote(UUID quoteId,Instant expiresAt,String modelVersion,String aspectRatio,String resolution,
                      Parameters videoParameters,List<String> missing,UUID materialKey) {}
  private record Ticket(String digest,Parameters terms,long expiresAt,UUID materialKey,String sealed) {}
  record Admission(VideoCatalog.Offer offer,Parameters parameters,List<VideoMaterials.Item> materials) {}
  private final VideoCatalog catalog;
  private final JdbcTemplate jdbc;
  private final ObjectMapper json;
  private final StringRedisTemplate redis;
  private final ObjectStorage storage;
  private final ImageQuoteService shared;
  private final VideoMaterialService media;

  public VideoQuoteService(JdbcTemplate jdbc,ObjectMapper json,StringRedisTemplate redis,ObjectStorage storage,ImageQuoteService shared,VideoMaterialService media) {
    this.media=media;
    this.catalog=new VideoCatalog(jdbc,json);
    this.jdbc=jdbc; this.json=json; this.redis=redis; this.storage=storage; this.shared=shared;
  }

  @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
  public Models models(String search,int offset,int limit) {
    String term=Objects.toString(search,"").strip().toLowerCase(Locale.ROOT);
    if (offset<0 || limit<1 || limit>50 || term.length()>100) throw new InvalidTaskException();
    var directory=catalog.directory(false);
    if (!catalog.ready()) return new Models(directory.revision(),null,List.of(),0,false);
    UUID id=directory.defaultId();
    var matches=catalog.list().stream().filter(o->o.enabled() && o.routable())
        .filter(o->(o.config().name()+" "+Objects.toString(o.config().englishName(),"")).toLowerCase(Locale.ROOT).contains(term))
        .sorted(Comparator.comparing(o->!o.id().equals(id))).toList();
    var now=Instant.now();
    return new Models(directory.revision(),id,matches.stream().skip(offset).limit(limit).map(o->model(o,id,now)).toList(),
        matches.size(),true);
  }

  @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
  public Options options(UUID id) {
    var o=require(id,null,false);
    var materials=o.materials()!=null && media.ready()?o.materials():null;
    return new Options(model(o,catalog.directory(false).defaultId(),Instant.now()),o.config().modes().stream()
        .map(m->new Mode(m.id(),m.fields().get("ratio"),o.config().fields().get("resolution"),
          m.fields().get("duration").stream().map(Integer::valueOf).toList(),VideoReference.of(m),
          "text".equals(m.id())?materials:null, materials!=null && "text".equals(m.id()) && media.uploadEnabled())).toList());
  }

  private static ImageQuoteService.Model model(VideoCatalog.Offer o,UUID defaultId,Instant now) {
    var c=o.config();
    return new ImageQuoteService.Model(o.id(),o.token(),c.name(),c.englishName(),c.description(),c.englishDescription(),
        c.modes().stream().map(ModelDraft.Choice::id).toList(),c.modes().stream().anyMatch(m->!m.inputs().isEmpty())?1:0,
        o.minimum(now),o.id().equals(defaultId),null);
  }

  private VideoCatalog.Offer require(UUID id,String token,boolean lock) {
    if (!catalog.ready()) throw new SelectionChangedException("MODEL_UNAVAILABLE","视频服务暂不可用，请稍后重试");
    var o=catalog.find(id,lock).filter(v->v.enabled() && v.routable()).orElseThrow(()->
        new SelectionChangedException("MODEL_UNAVAILABLE","视频模型已停用，请重新选择"));
    if (token!=null && !token.equals(o.token())) throw new SelectionChangedException("MODEL_CHANGED","视频模型已更新，请确认新规格和价格");
    return o;
  }

  void requireMediaUpload(UUID id,String version) {
    if (id==null || !ImageQuoteService.validToken(version) || require(id,version,false).materials()==null || !media.ready())
      throw new InvalidTaskException("当前视频模型不支持这组参考素材");
  }

  VideoReference upload(UUID id,String token,String mode) {
    if (id==null || !ImageQuoteService.validToken(token)) throw new InvalidTaskException();
    var ref=reference(require(id,token,false),mode);
    if (ref==null) throw new InvalidTaskException("文字模式不支持上传图片");
    return ref;
  }

  private static VideoReference reference(VideoCatalog.Offer o,String mode) {
    return VideoReference.of(o.config().modes().stream().filter(v->v.id().equals(mode)).findFirst()
        .orElseThrow(()->new InvalidTaskException("此视频模型未开放当前模式")));
  }

  public Quote quote(UUID user, Input input) {
    validate(input);
    if (shared.rate(user)>150) throw new RateLimitExceededException(60);
    var offer=require(input.modelId(),input.modelVersion(),false);
    var quote=resolve(user,input,offer,false);
    if (quote.quoteId()==null) return quote;
    var ttl=Duration.between(Instant.now(),quote.expiresAt());
    if (ttl.isNegative() || ttl.isZero()) throw new PricingChangedException();
    var ticket=new Ticket(shared.digest(input),quote.videoParameters(),quote.expiresAt().toEpochMilli(),
        quote.materialKey(),media.seal(input.materials(),json));
    try { redis.opsForValue().set(key(user,quote.quoteId()),json.writeValueAsString(ticket),ttl); }
    catch (DataAccessException | com.fasterxml.jackson.core.JsonProcessingException ex) { throw new ImageQuoteService.QuoteUnavailableException(); }
    return quote;
  }

  Admission accept(UUID user,Create request) {
    validate(request.input(null));
    var offer=require(request.modelId(),request.modelVersion(),true);
    Ticket ticket;
    try {
      String value=redis.opsForValue().get(key(user,request.quoteId()));
      ticket=value==null?null:json.readValue(value,Ticket.class);
    } catch (DataAccessException | com.fasterxml.jackson.core.JsonProcessingException ex) { throw new ImageQuoteService.QuoteUnavailableException(); }
    if (ticket==null || System.currentTimeMillis()>=ticket.expiresAt())
      throw new SelectionChangedException("QUOTE_EXPIRED","视频报价已过期，请确认新价格");
    if (!Objects.equals(request.materialKey(),ticket.materialKey()))
      throw new SelectionChangedException("QUOTE_MISMATCH","视频参数或素材已变化，请重新报价");
    var input=request.input(media.unseal(ticket.sealed(),json));
    if (!ticket.digest().equals(shared.digest(input))) throw new SelectionChangedException("QUOTE_MISMATCH","视频参数或素材已变化，请重新报价");
    var terms=resolve(user,input,offer,true);
    if (!terms.missing().isEmpty()) throw new InvalidTaskException("请补全制作视频所需的内容和素材");
    if (!terms.videoParameters().equals(ticket.terms()) || System.currentTimeMillis()>=ticket.expiresAt()) throw new PricingChangedException();
    return new Admission(offer,terms.videoParameters(),input.materials());
  }

  private static String key(UUID user,UUID id) { return "dreamspace:video-quote:"+user+":"+id; }

  private static void validate(Input s) {
    if (s==null || !"video".equals(s.mediaType()) || s.modelId()==null || !ImageQuoteService.validToken(s.modelVersion())
        || s.mode()==null || s.resolution()==null || s.aspectRatio()==null
        || s.referenceObjectKey()!=null && !validReferenceKey(s.referenceObjectKey())) throw new InvalidTaskException();
    if (s.prompt()!=null && s.prompt().length()>MAX_PROMPT_LENGTH) throw new PromptTooLongException();
  }

  private Quote resolve(UUID user,Input s,VideoCatalog.Offer offer,boolean lock) {
    var ref=reference(offer,s.mode());
    if (s.referenceObjectKey()!=null) {
      if (ref==null) throw new InvalidTaskException("文字生视频不支持素材");
      if (!s.aspectRatio().equals(ratio(user,s.referenceObjectKey(),ref,lock)))
        throw new InvalidTaskException("所选画幅与素材不一致，请跟随图片方向");
    }
    var counts=media.validate(user,s,offer,lock);
    var tariff=offer.prices();
    var matrix=DraftPricing.validate(true,offer.config(),tariff);
    if (matrix.missing()!=0) throw new GenerationOptionsService.ModelUnavailableException();
    var now=Instant.now();
    var selection=new ModelDraft.Selection(s.mode(), Map.of("ratio",s.aspectRatio(),"count","1",
        "duration",Integer.toString(s.durationSeconds()),"resolution",s.resolution()),
        ref!=null && s.referenceObjectKey()!=null?Map.of(ref.role(),1):Map.of());
    DraftPricing.Estimate estimate;
    try { estimate=DraftPricing.estimate(offer.config(),tariff,matrix,selection,now); }
    catch (IllegalArgumentException | org.springframework.web.server.ResponseStatusException ex) { throw new InvalidTaskException("请选择已开放的画幅、清晰度和时长"); }
    var q=estimate.quote();
    if (q==null || q.count()!=1) throw new GenerationOptionsService.ModelUnavailableException();
    var price=new Parameters(s.mode(),VideoProfile.role(s.mode()),q.seconds(),q.unit(),q.points(),q.total(),q.spec(),q.promotional(),counts);
    var missing=new ArrayList<>(estimate.missingInputs());
    if (s.prompt()==null || s.prompt().isBlank()) missing.add("prompt");
    return new Quote(missing.isEmpty()?UUID.randomUUID():null,ImageQuoteService.deadline(now,tariff.promoStart(),tariff.promoEnd()),
        offer.token(),s.aspectRatio(),s.resolution(),price,List.copyOf(missing),counts!=null && missing.isEmpty()?UUID.randomUUID():null);
  }

  void attach(UUID user,UUID task,List<VideoMaterials.Item> items) {
    media.attach(user,task,items);
  }

  private String ratio(UUID user,String key,VideoReference limit,boolean lock) {
    var rows=jdbc.queryForList("""
        select content_type,pixel_width,pixel_height,byte_size,display_swap,object_key
        from generation_reference_uploads where user_id=? and reference_key=? and deleted_at is null
          and (expires_at is null or expires_at>now())
        """+(lock?" for update":""),user,key);
    if (rows.size()!=1) throw new ImageQuoteService.ReferenceSelectionException(true);
    var row=rows.getFirst();
    int w=(int)row.get("pixel_width"),h=(int)row.get("pixel_height");
    long size=((Number)row.get("byte_size")).longValue();
    if (size<1 || size>limit.maxBytes()) throw new ImageQuoteService.ReferenceSelectionException(false);
    boolean swap=displaySwap(storage,row,size);
    try { return limit.ratio((String)row.get("content_type"),swap?h:w,swap?w:h,size); }
    catch (IllegalArgumentException ex) { throw new InvalidTaskException(ex.getMessage()); }
  }

  static boolean displaySwap(ObjectStorage storage,Map<String,Object> row,long size) {
    if (size<1 || size>10_000_000L) throw new ImageQuoteService.ReferenceSelectionException(false);
    Boolean swap=(Boolean)row.get("display_swap");
    if (swap==null) {
      try (var stream=storage.get((String)row.get("object_key"))) {
        var bytes=stream.readNBytes((int)size+1);
        if (bytes.length!=size) throw new ImageQuoteService.ReferenceSelectionException(true);
        swap=VideoReference.swapped(bytes);
      } catch (java.io.IOException | RuntimeException ex) { throw new ImageQuoteService.ReferenceSelectionException(true); }
    }
    return swap;
  }
}
