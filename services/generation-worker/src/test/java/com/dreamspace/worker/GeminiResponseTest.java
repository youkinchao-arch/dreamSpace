package com.dreamspace.worker;

import static org.junit.jupiter.api.Assertions.*;

import com.dreamspace.shared.images.ImagePayloadValidator;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class GeminiResponseTest {
  private static final String INLINE = "{\"inlineData\":{\"mimeType\":\"image/png\",\"data\":\"iQ==\"}}";

  private byte[] parse(String body) throws IOException {
    try (var input = new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8))) {
      return GeminiResponse.read(new ObjectMapper(), input).getFirst().bytes();
    }
  }

  private String candidate(String parts) {
    return "{\"content\":{\"parts\":[" + parts + "]},\"finishReason\":\"STOP\"}";
  }

  private String result(String parts) {
    return "{\"candidates\":[" + candidate(parts) + "]}";
  }

  @Test void requiresExactlyOneInlineImageFromOneSuccessfulCandidate() {
    String text = "{\"text\":\"description\"}";
    for (String body : new String[] {
        result(text), result(INLINE + "," + INLINE), result(INLINE).replace("png","jpeg"),
        result(INLINE).replace("STOP","SAFETY"), result(INLINE) + "{}",
        result(INLINE + ",{\"fileData\":{\"fileUri\":\"https://example.invalid/image\"}}"),
        "{\"candidates\":[" + candidate(INLINE) + "," + candidate(text) + "]}",
        result(INLINE).replace("\"data\":", "\"data\":\"iQ==\",\"data\":")
    }) assertThrows(IOException.class, () -> parse(body));
  }

  @Test void checksDecodedDimensionsAgainstResolutionAndRatio() throws Exception {
    var bytes = new ByteArrayOutputStream();
    ImageIO.write(new BufferedImage(1000, 500, BufferedImage.TYPE_INT_RGB), "png", bytes);
    var image = parse(result("{\"text\":\"ok\"}," +
        INLINE.replace("iQ==", Base64.getEncoder().encodeToString(bytes.toByteArray()))));
    assertArrayEquals(bytes.toByteArray(), image);
    var metadata = ImagePayloadValidator.validate(image);
    GeminiResponse.verify(image, metadata, request("2:1", "1K"));
    assertThrows(IOException.class, () -> GeminiResponse.verify(image, metadata, request("16:9", "1K")));
    assertThrows(IOException.class, () -> GeminiResponse.verify(image, metadata, request("2:1", "2K")));
  }

  private ImageProvider.Request request(String ratio, String resolution) {
    return new ImageProvider.Request("example", ratio, resolution, 1, "key", "auto", null, null, null, null, null);
  }
}
