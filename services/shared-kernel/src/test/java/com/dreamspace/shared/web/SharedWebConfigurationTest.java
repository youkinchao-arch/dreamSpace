package com.dreamspace.shared.web;

import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import com.dreamspace.shared.storage.ProductionConfigurationGuard;

class SharedWebConfigurationTest {
  @Test void importsProductionConfigurationGuard() {
    Import importAnnotation = SharedWebConfiguration.class.getAnnotation(Import.class);
    assertTrue(Arrays.asList(importAnnotation.value()).contains(ProductionConfigurationGuard.class));
  }
}
