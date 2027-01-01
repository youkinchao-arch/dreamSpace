package com.dreamspace.user.generation;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

class ImageRequestReaderTest {
  private final ImageRequestReader reader = new ImageRequestReader(new ObjectMapper());

  @ParameterizedTest
  @ValueSource(strings={"\"imageCount\":1.9", "\"imageCount\":\"2\"", "\"imageCount\":1,\"imageCount\":2",
      "\"imageCount\":1,\"points\":1", "\"modelId\":null", "\"quoteId\":\"\"", "\"provider\":\"test\""})
  void rejectsCoercionDowngradeAndUnknownFields(String field) {
    byte[] body=("{"+field+"}").getBytes(StandardCharsets.UTF_8);
    assertThrows(GenerationTaskService.InvalidTaskException.class,()->reader.task(body));
    assertThrows(GenerationTaskService.InvalidTaskException.class,()->reader.quote(body));
  }

  @ParameterizedTest
  @ValueSource(strings={"null", "\"a\"", "[null]", "[42]", "[true]", "[{}]", "[] ,\"referenceObjectKey\":null"})
  void rejectsInvalidArraysEvenWithModel(String refs) {
    byte[] raw=("{\"imageCount\":1,\"modelId\":\"0a123456-1111-4222-b333-440000000001\",\"referenceObjectKeys\":"+refs+"}").getBytes(StandardCharsets.UTF_8);
    assertThrows(GenerationTaskService.InvalidTaskException.class,()->reader.quote(raw));
    assertThrows(GenerationTaskService.InvalidTaskException.class,()->reader.task(raw));
  }

  @Test void arraysCannotDowngradeToLegacyOrSilentlyChangeOrder() {
    String a="reference/00000000-0000-4000-8000-000000000001";
    String b="reference/00000000-0000-4000-8000-000000000002";
    String tail="\"imageCount\":1,\"referenceObjectKeys\":[\""+b+"\",\""+a+"\"]}";
    assertThrows(GenerationTaskService.InvalidTaskException.class,()->reader.task(("{"+tail).getBytes(StandardCharsets.UTF_8)));
    var raw=("{\"modelId\":\"0a123456-1111-4222-b333-440000000001\","+tail).getBytes(StandardCharsets.UTF_8);
    assertEquals(java.util.List.of(b,a),reader.quote(raw).references());
    assertEquals(reader.quote(raw),reader.task(raw).quoteInput());
    assertThrows(GenerationTaskService.InvalidTaskException.class,()->ImageQuoteService.referenceList(null,java.util.List.of(a,a)));
    assertThrows(GenerationTaskService.InvalidTaskException.class,()->ImageQuoteService.referenceList(a,java.util.List.of()));
  }

  @Test void oldAndNewRequestsRemainDistinct() {
    String old="\"imageCount\":2,\"prompt\":\"原图\",\"resolution\":\"2K\",\"aspectRatio\":\"智能\"";
    String model="\"modelId\":\"0a123456-1111-4222-b333-440000000001\",\"modelVersion\":\"1:1\",\"mode\":\"text\"";
    assertFalse(reader.task(("{"+old+"}").getBytes(StandardCharsets.UTF_8)).selected());
    assertEquals(2,reader.quote(("{"+old+","+model+"}").getBytes(StandardCharsets.UTF_8)).imageCount());
    assertThrows(GenerationTaskService.InvalidTaskException.class,
        ()->reader.task(("{"+old+","+model+",\"pricingVersion\":null}").getBytes(StandardCharsets.UTF_8)));
  }
}
