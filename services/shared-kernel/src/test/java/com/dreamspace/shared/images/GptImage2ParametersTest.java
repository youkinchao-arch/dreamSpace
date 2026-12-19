package com.dreamspace.shared.images;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class GptImage2ParametersTest {
  @Test void everyPresetIsAValidModelSize() {
    for (String resolution : GptImage2Parameters.RESOLUTIONS) {
      for (String ratio : GptImage2Parameters.ASPECT_RATIOS) {
        var params = GptImage2Parameters.normalize(ratio, resolution, null, null, null, null);
        GptImage2Parameters.validateSize(params.size());
        assertEquals(resolution, params.resolution());
        if ("智能".equals(ratio)) assertEquals("auto", params.size());
      }
    }
    assertThrows(IllegalArgumentException.class, () -> GptImage2Parameters.effectiveResolution("智能", "8K"));
  }

  @Test void rejectsUnsupportedSizesAndParameterCombinations() {
    assertThrows(IllegalArgumentException.class, () -> GptImage2Parameters.validateSize("4096x4096"));
    GptImage2Parameters.validateSize("2048x1024");
    assertThrows(IllegalArgumentException.class, () -> GptImage2Parameters.validateSize("2048x1025"));
    assertThrows(IllegalArgumentException.class, () -> GptImage2Parameters.normalize("1:1", "2K", "xhigh", "png", null, "opaque"));
    assertThrows(IllegalArgumentException.class, () -> GptImage2Parameters.normalize("1:1", "2K", "auto", "gif", null, "opaque"));
    assertThrows(IllegalArgumentException.class, () -> GptImage2Parameters.normalize("1:1", "2K", "auto", "png", 50, "opaque"));
    assertThrows(IllegalArgumentException.class, () -> GptImage2Parameters.normalize("1:1", "2K", "auto", "jpeg", null, "transparent"));
  }

  @Test void supportsCompressionOnlyForJpegAndWebp() {
    assertEquals(60, GptImage2Parameters.normalize("16:9", "2K", "high", "webp", 60, "opaque").outputCompression());
    assertNull(GptImage2Parameters.normalize("16:9", "2K", "auto", "png", null, "auto").outputCompression());
  }
}
