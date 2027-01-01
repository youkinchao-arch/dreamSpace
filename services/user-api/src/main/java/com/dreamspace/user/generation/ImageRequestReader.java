package com.dreamspace.user.generation;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.type.LogicalType;
import java.io.IOException;
import java.util.List;
import org.springframework.stereotype.Component;

import static com.dreamspace.user.generation.GenerationTaskService.*;

/** Only generation admission uses this strict reader. Never coerce a fractional count or downgrade a malformed selection. */
@Component
final class ImageRequestReader {
  private final ObjectMapper strict;

  ImageRequestReader(ObjectMapper mapper) {
    strict=mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
            DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
        .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS);
    for (var shape: List.of(CoercionInputShape.Integer,CoercionInputShape.Float,CoercionInputShape.Boolean))
      strict.coercionConfigFor(LogicalType.Textual).setCoercion(shape,CoercionAction.Fail);
  }

  ImageQuoteService.Input quote(byte[] raw) { return read(raw,ImageQuoteService.Input.class); }
  CreateTask task(byte[] raw) { return read(raw,CreateTask.class); }

  boolean video(byte[] raw) {
    try { return "video".equals(strict.readTree(raw).path("mediaType").asText()); }
    catch (IOException invalid) { throw new InvalidTaskException(); }
  }

  <T> T read(byte[] raw,Class<T> type) {
    try {
      var body=strict.readTree(raw);
      if (body==null || !body.isObject()) throw new InvalidTaskException();
      if (body.has("mediaType") && (type==CreateTask.class || type==ImageQuoteService.Input.class)) {
        if (!"image".equals(body.path("mediaType").asText())) throw new InvalidTaskException();
        ((com.fasterxml.jackson.databind.node.ObjectNode)body).remove("mediaType");
      }
      if (body.has("referenceObjectKeys")) {
        var refs=body.get("referenceObjectKeys");
        if (body.has("referenceObjectKey") || !body.has("modelId") || !refs.isArray() || refs.size()>14)
          throw new InvalidTaskException("请按所选模型提交有序参考图，不能混用单图和多图字段");
        for (var key:refs) if (!key.isTextual()) throw new InvalidTaskException("参考图标识无效");
      }
      if (type==CreateTask.class && body.has("pricingVersion") &&
          (body.has("modelId") || body.has("modelVersion") || body.has("mode") || body.has("quoteId")))
        throw new InvalidTaskException("请勿混用新旧报价参数");
      for (String field:List.of("modelId","modelVersion","mode","quoteId"))
        if (body.has(field) && (!body.get(field).isTextual() || body.get(field).asText().isBlank()))
          throw new InvalidTaskException();
      return strict.treeToValue(body,type);
    } catch (IOException | IllegalArgumentException invalid) {
      throw new InvalidTaskException("请检查生成参数、数量和报价信息");
    }
  }
}
