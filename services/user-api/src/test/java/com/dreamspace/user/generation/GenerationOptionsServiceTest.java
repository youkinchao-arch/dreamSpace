package com.dreamspace.user.generation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import org.junit.jupiter.api.Test;

class GenerationOptionsServiceTest {
  @Test
  void exposesOnlyConfirmedUserFacingOptions() {
    GenerationOptionsService.GenerationOptions options =
        new GenerationOptionsService().getAvailableOptions();

    assertEquals(9, options.aspectRatios().size());
    assertEquals("1:1", options.aspectRatios().get(5));
    assertEquals(java.util.List.of("2K", "4K"), options.resolutions());
    assertEquals(8, options.maxImagesPerTask());
    assertEquals(1, options.pointsPerImage());
    assertFalse(options.imageCounts().isEmpty());
  }
}
