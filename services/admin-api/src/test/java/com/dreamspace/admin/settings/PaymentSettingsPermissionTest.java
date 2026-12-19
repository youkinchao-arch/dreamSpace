package com.dreamspace.admin.settings;
import com.dreamspace.admin.auth.*;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
class PaymentSettingsPermissionTest {
 @RestController static class Probe {@GetMapping("/api/admin/system-settings/payment") List<String> read(){return List.of();}@PutMapping("/api/admin/system-settings/payment") void save(){}}
 @Test void writesRequireSettingsWritePermission()throws Exception{var auth=mock(AdminAuthService.class);when(auth.require("reader")).thenReturn(new AdminAuthService.Session("read",Instant.now().plusSeconds(60),new String[]{"system_settings.read"}));when(auth.require("writer")).thenReturn(new AdminAuthService.Session("write",Instant.now().plusSeconds(60),new String[]{"system_settings.write"}));MockMvc mvc=MockMvcBuilders.standaloneSetup(new Probe()).addFilters(new AdminAuthFilter(auth)).build();mvc.perform(get("/api/admin/system-settings/payment")).andExpect(status().isUnauthorized());mvc.perform(get("/api/admin/system-settings/payment").header("Authorization","Bearer reader")).andExpect(status().isOk());mvc.perform(put("/api/admin/system-settings/payment").header("Authorization","Bearer reader")).andExpect(status().isForbidden());mvc.perform(put("/api/admin/system-settings/payment").header("Authorization","Bearer writer")).andExpect(status().isOk());}
}
