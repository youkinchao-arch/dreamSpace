package com.dreamspace.worker;

import com.dreamspace.shared.http.BoundedEnvelope;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.dreamspace.shared.images.ImageAdapter;
import com.dreamspace.shared.images.ImageApi;
import com.dreamspace.shared.images.ImageProfile;
import com.dreamspace.shared.images.ImagePayloadValidator;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Component
public class HttpImageProvider implements ImageProvider {
  private static final Logger log = LoggerFactory.getLogger(HttpImageProvider.class);
  private final ObjectMapper json;
  private final HttpClient client;
  private final HttpClient qwenClient;
  private final PublicImageDownloader publicDownloads;
  private final Download imageDownload;
  private final java.util.function.Predicate<URI> keepAliveGateway;
  @FunctionalInterface interface Download { byte[] get(URI uri,int timeoutMs) throws Exception; }
  @Autowired
  public HttpImageProvider(ObjectMapper json) {
    this(json, HttpClient.newBuilder()
        // The authenticated generation request is never replayed across a redirect.
        .followRedirects(HttpClient.Redirect.NEVER)
        .connectTimeout(Duration.ofSeconds(10)).build(), HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(10)).build(), null,
        ImageGatewayTransport::supports);
  }
  HttpImageProvider(ObjectMapper json, HttpClient client, HttpClient qwenClient, Download imageDownload) {
    this(json,client,qwenClient,imageDownload,uri->false);
  }
  HttpImageProvider(ObjectMapper json, HttpClient client, HttpClient qwenClient, Download imageDownload,
      java.util.function.Predicate<URI> keepAliveGateway) {
    this.json=json; this.client=client; this.qwenClient=qwenClient;
    this.keepAliveGateway=keepAliveGateway;
    this.publicDownloads=imageDownload==null?new PublicImageDownloader():null;
    this.imageDownload=imageDownload==null?publicDownloads::download:imageDownload;
  }
  @PreDestroy void closeDownloads() throws IOException { if (publicDownloads!=null) publicDownloads.close(); }

  @Override public Result generate(Endpoint e, Request r) throws Exception {
    if (e.apiKey() == null || e.apiKey().isBlank()) throw new IllegalStateException("模型节点未配置 API Key");
    String protocol = e.protocol() == null ? "" : e.protocol().trim().toLowerCase(java.util.Locale.ROOT);
    if (!ImageAdapter.LEGACY.equals(e.adapter())) {
      if (!e.matchesProfile())
        throw new IllegalArgumentException("模型版本、协议与节点不匹配");
      return generatePublished(e,r,ImageProfile.of(e.adapter()));
    }
    if (r.referenceCount()>1) throw new IllegalArgumentException("Legacy image request only accepts one reference");
    if (!protocol.equals("openai_images") && !protocol.equals("xai_images")) {
      // A configured enum is not an implemented adapter. Never silently send an
      // OpenAI-shaped payload to xAI/custom until their contracts are verified.
      throw new IllegalStateException("图片协议适配尚未完成");
    }
    if (r.referenceImage() != null && !protocol.equals("openai_images"))
      throw new IllegalStateException("当前节点不支持 GPT Image 2 参考图编辑");
    URI url = ImageApi.endpoint(e.baseUrl(), r.referenceImage() == null ? "/images/generations" : "/images/edits");
    var requestPayload = payload(protocol, e, r);
    MultipartBody multipart = r.referenceImage() == null ? null : multipart(requestPayload, r.referenceImage());
    byte[] requestBody = multipart == null ? json.writeValueAsBytes(requestPayload) : multipart.bytes();
    String boundary = multipart == null ? null : multipart.boundary();
    String requestType = r.referenceImage() == null ? "application/json" : "multipart/form-data; boundary=" + boundary;
    // Only structural parameters; never credentials, URL, prompt or image bytes.
    log.info("Image request parameters: role={}, protocol={}, ratio={}, resolution={}, count={}, size={}, quality={}, format={}, edit={}, idempotency={}",
        e.role(), protocol, r.aspectRatio(), r.resolution(), r.count(), requestPayload.get("size"), r.quality(),
        r.outputFormat(), r.referenceImage() != null, shortHash(r.idempotencyKey()));
    HttpRequest.Builder requestBuilder = HttpRequest.newBuilder(url).timeout(Duration.ofMillis(e.timeoutMs()))
        .header("Authorization", "Bearer " + e.apiKey()).header("Content-Type", requestType);
    if (r.idempotencyKey() != null && !r.idempotencyKey().isBlank()) {
      // Gateways that support the standard header can collapse a primary and
      // backup attempt for the same logical task. Gateways that do not support
      // it simply ignore the correlation header.
      requestBuilder.header("Idempotency-Key", r.idempotencyKey());
    }
    HttpRequest req = requestBuilder.POST(HttpRequest.BodyPublishers.ofByteArray(requestBody)).build();
    HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString());
    if (resp.statusCode() / 100 == 3)
      throw new ResultRetrievalException(resp.statusCode(),"unconfirmed_generation_redirect");
    if (resp.statusCode() / 100 != 2) {
      throw new ProviderException(resp.statusCode(), resp.body(), requestId(resp));
    }
    // A gateway landing page is not a generation result. Never send a second paid
    // request for a 2xx response. Leave ambiguous JSON/partial responses on the normal timer.
    String mime = resp.headers().firstValue("content-type").orElse("").split(";", 2)[0].strip();
    if ("text/html".equalsIgnoreCase(mime) && resp.body() != null) {
      String start = resp.body().stripLeading();
      if (start.regionMatches(true, 0, "<!doctype html", 0, 14)
          || start.regionMatches(true, 0, "<html", 0, 5))
        throw new ResultRetrievalException(resp.statusCode(), "invalid_html");
    }
    JsonNode root = null;
    try {
      root = json.readTree(resp.body());
      JsonNode data = root == null ? null : root.get("data");
      if (data == null && root != null && root.has("error")) {
        String requestId = firstText(root.path("error"), "request_id", "requestId", "trace_id", "traceId");
        if (requestId.isBlank()) requestId = requestId(resp);
        throw new UpstreamErrorException(resp.statusCode(), upstreamErrorDiagnostic(resp, root), requestId);
      }
      if (data == null) {
        throw new ResultRetrievalException(resp.statusCode(), resultDiagnostic(resp, root, "response_shape:data_missing"));
      }
      if (!data.isArray()) {
        throw new ResultRetrievalException(resultDiagnostic(resp, root, "response_shape:data_" + data.getNodeType().name().toLowerCase(java.util.Locale.ROOT)));
      }
      if (data.isEmpty()) {
        throw new ResultRetrievalException(resultDiagnostic(resp, root, "response_shape:data_empty"));
      }
      if (data.size() > r.count()) {
        throw new ResultRetrievalException(resultDiagnostic(resp, root, "response_shape:count_" + data.size() + "_requested_" + r.count()));
      }
      // Keep legacy base64/data responses and their partial-result semantics intact. Signed
      // responses use the same public transport and recovery as published adapters.
      if (r.receipts()!=null && java.util.stream.StreamSupport.stream(data.spliterator(),false)
          .anyMatch(item -> legacyLink(item)!=null)) {
        var rows=new ArrayList<Gpt26Response.Item>();
        for (var item:data) {
          String link=legacyLink(item);
          if (item.hasNonNull("mime_type") && !mimeType(r.outputFormat()).equals(item.path("mime_type").asText()))
            rows.add(new Gpt26Response.Item(null,new byte[0]));
          else if (link!=null) rows.add(new Gpt26Response.Item(link,null));
          else {
            var inline=decodeItem(item,resp,root,e.timeoutMs(),r.outputFormat());
            rows.add(new Gpt26Response.Item(null,inline.image()==null?new byte[0]:inline.image().bytes()));
          }
        }
        return retrieve(e,r,rows,resp.statusCode(),publicRequestId(requestId(resp)),null);
      }
      final JsonNode parsedRoot = root;
      List<Image> out = new ArrayList<>();
      List<String> itemFailures = new ArrayList<>();
      try (ExecutorService downloads = Executors.newVirtualThreadPerTaskExecutor()) {
        List<Future<DownloadOutcome>> pending = new ArrayList<>();
        for (JsonNode n : data) {
          pending.add(downloads.submit(() -> decodeItem(n, resp, parsedRoot, e.timeoutMs(), r.outputFormat())));
        }
        for (Future<DownloadOutcome> item : pending) {
          try {
            DownloadOutcome outcome = item.get();
            if (outcome.isInterrupted()) throw new InterruptedException();
            if (outcome.image() != null) out.add(outcome.image());
            else itemFailures.add(outcome.failure());
          } catch (ExecutionException failedDownload) {
            if (failedDownload.getCause() instanceof InterruptedException interrupted) throw interrupted;
            String cause = failedDownload.getCause() == null
                ? "unknown" : failedDownload.getCause().getClass().getSimpleName();
            itemFailures.add("item_failed:" + cause);
          }
        }
      }
      String requestId = publicRequestId(requestId(resp));
      if (out.isEmpty()) {
        String stage = itemFailures.isEmpty() ? "item_empty_image" : String.join(",", itemFailures);
        throw new ResultRetrievalException(resp.statusCode(), resultDiagnostic(resp, root, stage));
      }
      String diagnostic = (out.size() < r.count() || !itemFailures.isEmpty())
          ? partialDiagnostic(out.size(), data.size(), r.count(), itemFailures) : null;
      log.info("Image provider result: role={}, status={}, request_id={}, requested={}, upstream_items={}, retrieved={}, partial={}",
          e.role(), resp.statusCode(), requestId, r.count(), data.size(), out.size(), diagnostic != null);
      return new Result(out, resp.statusCode(), requestId, diagnostic, data.size());
    } catch (InterruptedException interrupted) {
      throw interrupted;
    } catch (UpstreamErrorException upstreamError) {
      throw upstreamError;
    } catch (Exception invalidResult) {
      if (invalidResult instanceof ResultRetrievalException linked && linked.downloadFailure!=null) throw linked;
      String diagnostic = invalidResult instanceof ResultRetrievalException retrieval
          ? retrieval.diagnostic() : resultDiagnostic(resp, root, "decode_exception:" + invalidResult.getClass().getSimpleName());
      log.warn("Image provider result could not be decoded (status={}, diagnostic={})", resp.statusCode(), diagnostic);
      // Generation has already returned 2xx. A broken URL/body is NOT permission
      // to generate again on a backup node; also discard any private body/URL.
      throw new ResultRetrievalException(resp.statusCode(), diagnostic);
    }
  }

  private Result generatePublished(Endpoint e,Request r,ImageProfile profile) throws Exception {
    var wire=PublishedImageRequest.build(json,e,r);
    URI url=ImageApi.endpoint(e.baseUrl(), wire.path());
    var builder=HttpRequest.newBuilder(url).timeout(Duration.ofMillis(e.timeoutMs()))
        .header("Content-Type",wire.contentType());
    if (profile.gemini()) builder.header("x-goog-api-key",e.apiKey());
    else builder.header("Authorization","Bearer "+e.apiKey());
    if (r.idempotencyKey()!=null && !r.idempotencyKey().isBlank()) builder.header("Idempotency-Key",r.idempotencyKey());
    var request=builder.POST(wire.body()).build();
    if (keepAliveGateway.test(url)) {
      var response=new ImageGatewayTransport().send(request,(headers,body)->{
        if (profile==ImageProfile.QWEN) {
          byte[] envelope=body.readNBytes(128_001);
          if (envelope.length>128_000) throw new ResultRetrievalException(headers.status(),"qwen_invalid_response");
          return readQwen(r,headers.status(),headers.requestId(),envelope);
        }
        return readInline(e,r,profile,headers.status(),headers.requestId(),body);
      });
      return retrieve(e,r,response.body(),response.headers().status(),response.headers().requestId(),profile);
    }
    if (profile!=ImageProfile.QWEN) return generateInline(e,r,request,profile);
    // Keep the timeout through the whole response, including a gateway that has
    // sent headers but stops writing. Only a small JSON envelope is expected.
    var pending=qwenClient.sendAsync(request, info->new BoundedEnvelope());
    HttpResponse<byte[]> response;
    try { response=pending.get(e.timeoutMs(),TimeUnit.MILLISECONDS); }
    catch (InterruptedException stopped) { pending.cancel(true); throw stopped; }
    catch (TimeoutException timeout) { pending.cancel(true); throw new ImageTransportFailure(timeout,null,null); }
    catch (ExecutionException failed) { throw new ImageTransportFailure(failed,null,null); }
    int status=response.statusCode();
    String requestId=publicRequestId(requestId(response));
    return retrieve(e,r,readQwen(r,status,requestId,response.body()),status,requestId,profile);
  }

  private List<Gpt26Response.Item> readQwen(Request r,int status,String requestId,byte[] envelope) {
    JsonNode root;
    try { root=json.readTree(envelope); }
    catch (IOException invalid) { root=null; }
    checkStatus(status,requestId,root,"qwen",null);
    JsonNode data=root==null?null:root.path("data");
    if (data==null || !data.isArray() || data.isEmpty() || data.size()>r.count())
      throw new ResultRetrievalException(status,"qwen_result_count_unconfirmed");
    List<Gpt26Response.Item> rows=new ArrayList<>();
    for (var item:data) {
      String location=firstText(item,"url");
      if (location.isBlank()) throw new ResultRetrievalException(status,"qwen_result_url_missing");
      rows.add(new Gpt26Response.Item(location,null));
    }
    return rows;
  }

  private Result generateInline(Endpoint e,Request r,HttpRequest request,ImageProfile profile) throws Exception {
    long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(e.timeoutMs());
    var pending=qwenClient.sendAsync(request,HttpResponse.BodyHandlers.ofInputStream());
    HttpResponse<java.io.InputStream> response;
    try { response=pending.get(e.timeoutMs(),TimeUnit.MILLISECONDS); }
    catch (InterruptedException stopped) { pending.cancel(true); throw stopped; }
    catch (TimeoutException timeout) { pending.cancel(true); throw new ImageTransportFailure(timeout,null,null); }
    catch (ExecutionException failed) { throw new ImageTransportFailure(failed,null,null); }
    int status=response.statusCode();
    String requestId=publicRequestId(requestId(response));
    List<Gpt26Response.Item> rows;
    try (var body=response.body()) {
      var read=new java.util.concurrent.FutureTask<List<Gpt26Response.Item>>(() ->
          readInline(e,r,profile,status,requestId,body));
      Thread.startVirtualThread(read);
      try { rows=read.get(deadline-System.nanoTime(),TimeUnit.NANOSECONDS); }
      catch (TimeoutException timeout) { throw new ImageTransportFailure(timeout,status,requestId); }
      catch (ExecutionException failed) {
        if (failed.getCause() instanceof ProviderException rejection) throw rejection;
        if (failed.getCause() instanceof ImageTransportFailure transport) throw transport;
        if (failed.getCause() instanceof ResultRetrievalException invalid) throw invalid;
        throw new ResultRetrievalException(status,diagnosticName(profile)+"_invalid_response");
      } finally { read.cancel(true); }
    }
    return retrieve(e,r,rows,status,requestId,profile);
  }

  private List<Gpt26Response.Item> readInline(Endpoint e,Request r,ImageProfile profile,int status,String requestId,InputStream body)
      throws ImageTransportFailure {
    try {
      if (status/100!=2) {
        byte[] error=body.readNBytes(128_001);
        if (error.length>128_000) throw new IOException();
        checkStatus(status,requestId,json.readTree(error),diagnosticName(profile),
            ImageProfile.isZImageRelay(e.adapter(),e.modelId())?r:null);
      }
      return profile.gemini()?GeminiResponse.read(json,body):Gpt26Response.read(json,body,r.count());
    } catch (IOException | IllegalArgumentException failed) {
      var transport=new ImageTransportFailure(failed,status,requestId);
      if (transport.reason!=ImageTransportFailure.Reason.NETWORK) throw transport;
      throw new ResultRetrievalException(status,diagnosticName(profile)+"_invalid_response");
    }
  }

  private static void checkStatus(int status,String requestId,JsonNode root,String provider,Request zImage) {
    if (status/100==2) return;
    String code=root==null?"":firstText(root.path("error"),"code","type");
    if (code.isBlank() && root!=null) code=firstText(root,"code","type");
    if (provider.startsWith("gemini_")) {
      if (root==null) throw new ResultRetrievalException(status,provider+"_acceptance_unknown");
      String reason=firstText(root.path("error"),"status");
      if (status==429 && "RESOURCE_EXHAUSTED".equals(reason) ||
          status==401 && "UNAUTHENTICATED".equals(reason))
        throw new PublishedRejection(status,requestId,true,provider);
      if (status==400 && "INVALID_ARGUMENT".equals(reason) || status==403 && "PERMISSION_DENIED".equals(reason))
        throw new PublishedRejection(status,requestId,false,provider);
      throw new ResultRetrievalException(status,provider+"_acceptance_unknown");
    }
    boolean temporary=status==429 && Set.of("Throttling","Throttling.RateQuota","Throttling.AllocationQuota","rate_limit_exceeded").contains(code)
        || status==401 && Set.of("InvalidApiKey","invalid_api_key").contains(code);
    boolean rejected=(status==400 || status==403 || status==422 || status==429)
        && Set.of("InvalidParameter","InvalidParameterError","invalid_request_error","DataInspectionFailed",
            "InputDataInspectionFailed","OutputDataInspectionFailed","content_policy_violation","Arrearage","AccessDenied").contains(code);
    if (temporary || rejected) throw new PublishedRejection(status,requestId,temporary,provider,
        zImage==null?null:rejectionDetail(root,code,zImage.referenceCount()>0));
    throw new ResultRetrievalException(status,provider+"_acceptance_unknown");
  }

  // Called only for the explicit codes above. Never store provider prose, arbitrary field names or values.
  private static String rejectionDetail(JsonNode root,String code,boolean edit) {
    JsonNode error=root.path("error").isObject()?root.path("error"):root;
    String parameter=firstText(error,"param","parameter","field");
    String field=switch (parameter) {
      case "image","image[]","image[0]" -> "image";
      case "model","prompt","size","n","mask","quality","output_format","response_format" -> parameter;
      default -> "";
    };
    String message=firstText(error,"message","detail").toLowerCase(java.util.Locale.ROOT);
    String reason=switch (code) {
      case "DataInspectionFailed","InputDataInspectionFailed","OutputDataInspectionFailed","content_policy_violation" -> "上游内容审核未通过";
      case "AccessDenied","InvalidApiKey","invalid_api_key" -> "上游鉴权或权限不足";
      case "Arrearage" -> "上游余额不足";
      case "Throttling","Throttling.RateQuota","Throttling.AllocationQuota","rate_limit_exceeded" -> "上游限流";
      default -> parameterReason(field,message,edit);
    };
    return reason+"（"+code+(field.isEmpty()?"":"，字段 "+field)+"）";
  }

  private static String parameterReason(String field,String message,boolean edit) {
    if ("content_moderation_rejected".equals(classification(message,"")) || message.contains("内容审核"))
      return "上游内容审核未通过";
    if (field.equals("prompt") || field.isEmpty() && (message.contains("prompt") || message.contains("提示词"))) {
      if (message.contains("too long") || message.contains("maximum length") || message.contains("at most")
          || message.contains("过长") || message.contains("不得超过") || message.contains("不能超过")
          || message.contains("max length")) return "提示词超过上游长度限制";
      if (field.equals("prompt")) return "上游拒绝了提示词参数";
    }
    if (edit && (field.equals("image") || field.isEmpty() &&
        (message.contains("image") || message.contains("图片") || message.contains("参考图")))) {
      if (message.contains("dimension") || message.contains("resolution") || message.contains("aspect ratio")
          || message.contains("尺寸") || message.contains("宽高")) return "参考图尺寸不符合上游要求";
      if (message.contains("too large") || message.contains("file size") || message.contains("too big")
          || message.contains("文件大小") || message.contains("过大")) return "参考图大小不符合上游要求";
      if (message.contains("format") || message.contains("mime") || message.contains("decode")
          || message.contains("格式") || message.contains("解码")) return "参考图格式或解码异常";
      if (message.contains("missing image") || message.contains("image is required") || message.contains("缺少图片"))
        return "上游未识别到参考图";
      if (field.equals("image")) return "上游拒绝了参考图参数";
    }
    return "上游拒绝了请求参数";
  }

  private static String diagnosticName(ImageProfile profile) {
    return switch (profile) {
      case GPT26 -> "gpt26";
      case QWEN -> "qwen";
      default -> profile.id();
    };
  }

  private Result retrieve(Endpoint e,Request r,List<Gpt26Response.Item> rows,int status,String requestId,ImageProfile profile)
      throws InterruptedException {
    int timeout=Math.min(30_000,e.timeoutMs());
    var locations=rows.stream().map(row -> row.url()==null ? "" : row.url()).toList();
    boolean hasUrls=locations.stream().anyMatch(url -> !url.isEmpty());
    boolean saved=false;
    if (hasUrls && r.receipts()!=null) {
      try {
        r.receipts().received(status,requestId,locations);
        saved=true;
      } catch (ImageResultReceipt.ReceiptUnavailable unavailable) {
        log.warn("Result link receipt unavailable; attempting the original download only");
      }
    }
    long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(timeout);
    var images=new java.util.TreeMap<Integer,Image>();
    var downloads=Executors.newVirtualThreadPerTaskExecutor();
    String failure=null;
    try {
      var items=new ArrayList<Future<Image>>();
      for (var row:rows) {
        items.add(downloads.submit(()->{
          byte[] bytes=row.bytes()!=null?row.bytes():imageDownload.get(URI.create(row.url()),timeout);
          return validate(bytes,profile,r.outputFormat(),r.size(),r);
        }));
      }
      for (int i=0;i<items.size();i++) {
        try { images.put(i,items.get(i).get(deadline-System.nanoTime(),TimeUnit.NANOSECONDS)); }
        catch (ExecutionException | TimeoutException failed) {
          if (failure==null) failure=failed.getCause() instanceof InvalidOutput ? "format" : ImageDownloadFailure.code(failed);
        }
      }
    } finally { downloads.shutdownNow(); }
    if (failure!=null) {
      String prefix=profile==null?"legacy":diagnosticName(profile);
      throw new ResultRetrievalException(status,prefix+"_result_download_or_format",
          hasUrls ? failure : null, hasUrls ? images : java.util.Map.of(), requestId, rows.size(), saved);
    }
    String partial=rows.size()==r.count()?null:partialDiagnostic(rows.size(),rows.size(),r.count(),List.of());
    return new Result(List.copyOf(images.values()),status,requestId,partial,rows.size());
  }

  // Shared with GET-only recovery. Replays must meet the original protocol, size and format checks.
  static Image validate(byte[] bytes,ImageProfile profile,String format,String size,Request request) throws InvalidOutput {
    try {
      if (profile==ImageProfile.GPT26) Gpt26Response.requireStaticPng(bytes);
      var metadata=ImagePayloadValidator.validate(bytes);
      if (profile==null) {
        if (!metadata.contentType().equals(mimeType(format))) throw new IOException();
      } else if (profile.gemini()) GeminiResponse.verify(bytes,metadata,request);
      else if (profile.relay()) StaticImageResult.verifyStatic(bytes,metadata);
      else if (profile!=ImageProfile.QWEN && profile!=ImageProfile.GPT26)
        StaticImageResult.verify(bytes,metadata,format,size);
      return new Image(bytes,metadata.contentType(),metadata.width(),metadata.height());
    } catch (IOException | RuntimeException invalid) { throw new InvalidOutput(); }
  }

  static final class InvalidOutput extends IOException {}

  static String publicRequestId(String value) {
    return value!=null && !value.regionMatches(true,0,"sk-",0,3)
        && value.matches("[a-zA-Z0-9_.-]{1,128}")?value:null;
  }

  private static String legacyLink(JsonNode item) {
    String url=item.path("url").asText("");
    return !item.path("b64_json").asText("").isBlank() || url.isBlank() || url.startsWith("data:") ? null : url;
  }

  private DownloadOutcome decodeItem(JsonNode n, HttpResponse<String> response, JsonNode root, int timeoutMs, String outputFormat) {
    try {
      String contentType = n.path("mime_type").isTextual() ? n.get("mime_type").asText() : mimeType(outputFormat);
      byte[] bytes;
      if (n.path("b64_json").isTextual() && !n.get("b64_json").asText().isBlank()) {
        bytes = Base64.getDecoder().decode(n.get("b64_json").asText());
      } else if (n.path("url").isTextual() && n.get("url").asText().startsWith("data:")) {
        String dataUri = n.get("url").asText();
        int comma = dataUri.indexOf(',');
        if (comma < 0 || !dataUri.substring(0, comma).contains(";base64"))
          return DownloadOutcome.failure("item_data_uri_not_base64");
        contentType = dataUri.substring(5, dataUri.indexOf(';'));
        bytes = Base64.getDecoder().decode(dataUri.substring(comma + 1));
      } else if (legacyLink(n)!=null) {
        bytes = imageDownload.get(URI.create(legacyLink(n)), timeoutMs);
      } else {
        return DownloadOutcome.failure("item_missing_b64_json_and_url");
      }
      if (bytes == null || bytes.length == 0) return DownloadOutcome.failure("item_empty_image");
      var metadata = com.dreamspace.shared.images.ImagePayloadValidator.validate(bytes);
      if (!metadata.contentType().equals(contentType) || !metadata.contentType().equals(mimeType(outputFormat)))
        return DownloadOutcome.failure("item_mime_type_mismatch");
      return DownloadOutcome.success(new Image(bytes, metadata.contentType(), metadata.width(), metadata.height()));
    } catch (Exception failure) {
      if (failure instanceof InterruptedException) return DownloadOutcome.interruptedOutcome();
      String code=ImageDownloadFailure.code(failure);
      if (code.startsWith("http_")) return DownloadOutcome.failure("image_download_"+code);
      return DownloadOutcome.failure("item_download_failed:" + failure.getClass().getSimpleName());
    }
  }

  private static String partialDiagnostic(int retrieved, int total, int requested, List<String> failures) {
    String value = "partial_result:retrieved_" + retrieved + "_of_" + total
        + ";requested_" + requested + ";failed_items=" + (failures.isEmpty() ? "none" : String.join(",", failures));
    return value.substring(0, Math.min(280, value.length()));
  }

  private static String shortHash(String value) {
    if (value == null || value.isBlank()) return "none";
    return sha256(value).substring(0, 12);
  }

  private record DownloadOutcome(Image image, String failure, boolean wasInterrupted) {
    static DownloadOutcome success(Image image) { return new DownloadOutcome(image, null, false); }
    static DownloadOutcome failure(String failure) { return new DownloadOutcome(null, failure, false); }
    static DownloadOutcome interruptedOutcome() { return new DownloadOutcome(null, null, true); }
    boolean isInterrupted() { return wasInterrupted; }
  }

  private String upstreamErrorDiagnostic(HttpResponse<String> response, JsonNode root) {
    JsonNode error = root.path("error");
    String code = firstText(error, "code", "error_code", "type");
    String message = firstText(error, "message", "detail", "status");
    String requestId = firstText(error, "request_id", "requestId", "trace_id", "traceId");
    if (requestId.isBlank()) requestId = requestId(response);
    String raw = "upstream_error_2xx"
        + (code.isBlank() ? "" : ";code=" + safeToken(code))
        + (classification(message, code).isBlank() ? "" : ";reason=" + classification(message, code))
        + (message.isBlank() ? "" : ";message_sha256=" + sha256(message))
        + (requestId.isBlank() ? "" : ";request_id=" + safeToken(requestId));
    return raw.substring(0, Math.min(240, raw.length()));
  }

  private static String classification(String message, String code) {
    String value = ((message == null ? "" : message) + " " + (code == null ? "" : code))
        .toLowerCase(java.util.Locale.ROOT);
    if (value.contains("moderation") || value.contains("content policy") || value.contains("content_policy"))
      return "content_moderation_rejected";
    if (value.contains("access forbidden") || value.contains("forbidden") || value.contains("permission"))
      return "upstream_access_forbidden";
    if (value.contains("timeout") || value.contains("timed out")) return "upstream_timeout";
    return "";
  }

  private static String firstText(JsonNode node, String... fields) {
    if (node == null || node.isMissingNode()) return "";
    for (String field : fields) {
      JsonNode value = node.path(field);
      if (value.isTextual() && !value.asText().isBlank()) return value.asText().trim();
    }
    return "";
  }

  private static String safeToken(String value) {
    return value.replaceAll("[^a-zA-Z0-9_.:/+-]", "_").substring(0, Math.min(80, value.length()));
  }

  private static String sha256(String value) {
    try {
      byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
          .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
      return java.util.HexFormat.of().formatHex(digest).substring(0, 16);
    } catch (java.security.NoSuchAlgorithmException impossible) {
      return "unavailable";
    }
  }

  private static String requestId(HttpResponse<?> response) {
    return requestId(name->response.headers().firstValue(name).orElse(""));
  }

  static String requestId(java.util.function.Function<String,String> lookup) {
    for (String header : List.of("x-request-id", "request-id", "openai-request-id", "x-trace-id")) {
      String value = lookup.apply(header).trim();
      if (!value.isBlank()) return value;
    }
    return "";
  }

  private String resultDiagnostic(HttpResponse<String> response, JsonNode root, String stage) {
    String contentType = response.headers().firstValue("content-type").orElse("unknown");
    String rootFields = root == null || !root.isObject() ? "none"
        : java.util.stream.StreamSupport.stream(java.util.Spliterators.spliteratorUnknownSize(root.fieldNames(), 0), false)
            .limit(8).collect(java.util.stream.Collectors.joining(","));
    String raw = stage + ";content_type=" + contentType + ";root_fields=" + rootFields;
    return raw.replaceAll("[^a-zA-Z0-9_.,=:/+-]", "_").substring(0, Math.min(280, raw.length()));
  }

  java.util.Map<String,Object> payload(String protocol, Endpoint e, Request r) {
    var payload = new java.util.LinkedHashMap<String,Object>();
    payload.put("model", e.modelId());
    payload.put("prompt", r.prompt());
    payload.put("n", r.count());
    if (protocol.equals("xai_images")) {
      payload.put("aspect_ratio", r.aspectRatio());
      payload.put("resolution", resolution(r.resolution()));
    } else {
      com.dreamspace.shared.images.GptImage2Parameters.validateSize(r.size());
      payload.put("size", r.size());
      payload.put("quality", r.quality());
      payload.put("output_format", r.outputFormat());
      if (r.outputCompression() != null && !r.outputFormat().equals("png"))
        payload.put("output_compression", r.outputCompression());
      payload.put("background", r.background());
    }
    return payload;
  }

  private MultipartBody multipart(java.util.Map<String,Object> fields, ReferenceImage reference) throws java.io.IOException {
    if (!com.dreamspace.shared.images.GptImage2Parameters.supportedReferenceMime(reference.contentType()))
      throw new IllegalArgumentException("Unsupported GPT Image 2 reference MIME");
    String boundary = "ds-" + java.util.UUID.randomUUID().toString().replace("-", "");
    var out = new java.io.ByteArrayOutputStream();
    for (var entry : fields.entrySet()) {
      writeAscii(out, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + entry.getKey() + "\"\r\n\r\n");
      // Only the MIME framing is ASCII. Keep Chinese and all other prompt characters intact.
      out.writeBytes(String.valueOf(entry.getValue()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
      writeAscii(out, "\r\n");
    }
    String extension = switch (reference.contentType()) { case "image/jpeg" -> ".jpg"; case "image/webp" -> ".webp"; default -> ".png"; };
    writeAscii(out, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"image\"; filename=\"reference" + extension
        + "\"\r\nContent-Type: " + reference.contentType() + "\r\n\r\n");
    out.write(reference.bytes());
    writeAscii(out, "\r\n--" + boundary + "--\r\n");
    return new MultipartBody(out.toByteArray(), boundary);
  }
  private record MultipartBody(byte[] bytes, String boundary) {}
  private static void writeAscii(java.io.ByteArrayOutputStream out, String value) throws java.io.IOException {
    out.write(value.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
  }
  private static String mimeType(String format) {
    return switch (format == null ? "png" : format.toLowerCase(java.util.Locale.ROOT)) {
      case "jpeg", "jpg" -> "image/jpeg"; case "webp" -> "image/webp"; default -> "image/png";
    };
  }
  private String resolution(String value) {
    return switch (value == null ? "" : value.toUpperCase(java.util.Locale.ROOT)) {
      case "1K", "2K" -> value.toLowerCase(java.util.Locale.ROOT);
      case "4K" -> "4k";
      default -> throw new IllegalArgumentException("Unsupported image resolution");
    };
  }
  public static class ResultRetrievalException extends RuntimeException {
    private final String diagnostic;
    private final Integer httpStatus;
    final String downloadFailure;
    final java.util.Map<Integer,Image> partial;
    final String requestId;
    final Integer upstreamCount;
    final boolean saved;
    public ResultRetrievalException() { this(null, "unknown"); }
    public ResultRetrievalException(String diagnostic) { this(null, diagnostic); }
    public ResultRetrievalException(int httpStatus, String diagnostic) { this(Integer.valueOf(httpStatus), diagnostic); }
    private ResultRetrievalException(Integer httpStatus, String diagnostic) {
      this(httpStatus,diagnostic,null,java.util.Map.of(),null,null,false);
    }
    private ResultRetrievalException(Integer httpStatus,String diagnostic,String downloadFailure,
        java.util.Map<Integer,Image> partial,String requestId,Integer upstreamCount,boolean saved) {
      super("Image provider result retrieval failed");
      this.downloadFailure=downloadFailure;
      this.partial=java.util.Map.copyOf(partial);
      this.requestId=requestId;
      this.upstreamCount=upstreamCount;
      this.saved=saved;
      this.httpStatus = httpStatus;
      this.diagnostic = diagnostic == null || diagnostic.isBlank() ? "unknown" : diagnostic;
    }
    public String diagnostic() { return diagnostic; }
    public Integer httpStatus() { return httpStatus; }
  }
  public static class UpstreamErrorException extends ProviderException {
    public UpstreamErrorException(int status, String diagnostic) { this(status, diagnostic, null); }
    public UpstreamErrorException(int status, String diagnostic, String requestId) {
      super(status, diagnostic, requestId, true);
    }
  }
  static final class PublishedRejection extends ProviderException {
    final boolean retryable;
    final String detail;
    PublishedRejection(int status,String requestId,boolean retryable,String provider) {
      this(status,requestId,retryable,provider,null);
    }
    private PublishedRejection(int status,String requestId,boolean retryable,String provider,String detail) {
      super(status,provider+(retryable?"_rejected_temporary":"_rejected")+(detail==null?"":"："+detail),requestId,true);
      this.retryable=retryable;
      this.detail=detail;
    }
  }
  public static class ProviderException extends RuntimeException {
    public final int status;
    private final String requestId;
    // Keep a bounded, redacted provider diagnostic so the attempt log can
    // distinguish an upstream rejection from an internal worker error.
    public ProviderException(int status, String body) { this(status, body, false); }
    public ProviderException(int status, String body, String requestId) {
      this(status, body, requestId, false);
    }
    protected ProviderException(int status, String body, boolean preSanitized) {
      this(status, body, null, preSanitized);
    }
    protected ProviderException(int status, String body, String requestId, boolean preSanitized) {
      super("Image provider HTTP " + status + diagnosticSuffix(body, preSanitized));
      this.status = status;
      this.requestId = requestId == null || requestId.isBlank() ? null : requestId;
    }
    public String requestId() { return requestId; }
    private static String diagnosticSuffix(String body, boolean preSanitized) {
      if (body == null || body.isBlank()) return "";
      String value = preSanitized ? body : diagnostic(body);
      return value.isBlank() ? "" : ": " + value;
    }
    private static String diagnostic(String body) {
      if (body == null || body.isBlank()) return "";
      // Keep only bounded machine-readable identifiers. Free-form provider
      // messages may echo prompts, credentials, or other private request data.
      java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
          "(?i)\\\"(?:code|type|error_code)\\\"\\s*:\\s*\\\"([a-z0-9_.:-]{1,80})\\\"")
          .matcher(body);
      java.util.LinkedHashSet<String> codes = new java.util.LinkedHashSet<>();
      while (matcher.find() && codes.size() < 3) codes.add(matcher.group(1));
      String classification = classification(body, String.join(",", codes));
      if (!classification.isBlank()) codes.add("reason=" + classification);
      return String.join(", ", codes);
    }
  }
}
