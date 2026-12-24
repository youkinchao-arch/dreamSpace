package com.dreamspace.user.generation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import org.junit.jupiter.api.Test;

class GenerationOptionsServiceTest {
  @Test
  void exposesOnlyConfirmedUserFacingOptions() {
    GenerationOptionsService.GenerationOptions options =
        new GenerationOptionsService().getAvailableOptions();

    assertEquals(java.util.List.of("智能", "21:9", "16:9", "3:2", "4:3", "1:1", "4:5", "3:4", "2:3", "9:16"),
        options.aspectRatios());
    assertEquals(java.util.List.of("2K", "4K"), options.resolutions());
    assertEquals(8, options.maxImagesPerTask());
    assertEquals(1, options.pointsPerImage());
    assertFalse(options.imageCounts().isEmpty());
  }
}
