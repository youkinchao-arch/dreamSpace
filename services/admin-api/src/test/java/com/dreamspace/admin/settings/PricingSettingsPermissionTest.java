package com.dreamspace.admin.settings;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.dreamspace.admin.auth.*;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class PricingSettingsPermissionTest {
  @Test void operationsPermissionCannotReadOrWritePricingAndSettingsReadCannotWrite() throws Exception {
    var service=mock(PricingSettingsService.class); var auth=mock(AdminAuthService.class);
    when(auth.require("ops")).thenReturn(new AdminAuthService.Session("ops",Instant.now().plusSeconds(60),new String[]{"operations.read","operations.write"}));
    when(auth.require("reader")).thenReturn(new AdminAuthService.Session("reader",Instant.now().plusSeconds(60),new String[]{"system_settings.read"}));
    var mvc=MockMvcBuilders.standaloneSetup(new PricingSettingsAdminController(service)).addFilters(new AdminAuthFilter(auth)).build();
    for(String path:new String[]{"/api/admin/system-settings/pricing/image","/api/admin/operations/pricing"}) {
      mvc.perform(get(path).header("Authorization","Bearer ops")).andExpect(status().isForbidden());
      mvc.perform(put(path).header("Authorization","Bearer ops").contentType("application/json").content("{}")).andExpect(status().isForbidden());
      mvc.perform(put(path).header("Authorization","Bearer reader").contentType("application/json").content("{}")).andExpect(status().isForbidden());
    }
    mvc.perform(get("/api/admin/system-settings/pricing/image").header("Authorization","Bearer reader")).andExpect(status().isOk());
    verify(service).get("image");verifyNoMoreInteractions(service);
  }
  @Test void decimalOrStringPricesAreRejectedRatherThanTruncated() throws Exception {
    var service=mock(PricingSettingsService.class);
    var mvc=MockMvcBuilders.standaloneSetup(new PricingSettingsAdminController(service)).setControllerAdvice(new SystemSettingsErrorHandler()).build();
    for(String body:new String[]{"{\"version\":0,\"standard2k\":1.5}","{\"version\":0.1,\"standard2k\":10}","{\"version\":0,\"standard2k\":\"10\"}"})
      mvc.perform(put("/api/admin/system-settings/pricing/image").contentType("application/json").content(body)).andExpect(status().isBadRequest());
    verifyNoInteractions(service);
  }
}
