package com.dreamspace.shared.images;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class ImagePayloadValidatorTest {
  // Valid 1x1 PNG used only in local tests; no external image/service access.
  private static final byte[] PNG = Base64.getDecoder().decode(
      "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/pXcAAAAASUVORK5CYII=");

  @Test void sniffsAndDecodesPngInsteadOfTrustingTheDeclaredMime() {
    var metadata = ImagePayloadValidator.validate(PNG);
    assertEquals("image/png", metadata.contentType());
    assertEquals(1, metadata.width());
    assertEquals(1, metadata.height());
    assertEquals(PNG.length, metadata.byteSize());
  }

  @Test void rejectsMislabeledAndCorruptFiles() {
    assertThrows(ImagePayloadValidator.InvalidImageException.class,
        () -> ImagePayloadValidator.validate("not a png".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    byte[] corrupt = java.util.Arrays.copyOf(PNG, 20);
    assertThrows(ImagePayloadValidator.InvalidImageException.class, () -> ImagePayloadValidator.validate(corrupt));
  }
}
