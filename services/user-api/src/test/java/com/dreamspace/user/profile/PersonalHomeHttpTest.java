package com.dreamspace.user.profile;

import com.dreamspace.user.auth.*;
import com.dreamspace.shared.storage.ObjectStorage;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PersonalHomeHttpTest {
  @Test void unauthenticatedGalleryNeverQueriesImages() throws Exception {
    var auth = mock(UserAuthService.class); var home = mock(PersonalHomeService.class);
    var mvc = MockMvcBuilders.standaloneSetup(new PersonalHomeController(auth, home)).setControllerAdvice(new UserAuthErrorHandler()).build();
    mvc.perform(get("/api/user/profile/creations")).andExpect(status().isUnauthorized()); verifyNoInteractions(home);
  }
  @Test void galleryUsesSessionOwnerEvenWhenClientSuppliesAnotherUserAndIsNotCacheable() throws Exception {
    var auth = mock(UserAuthService.class); var home = mock(PersonalHomeService.class); UUID owner = UUID.randomUUID();
    when(auth.require("test")).thenReturn(new UserAuthService.Session(owner, "private@example.test", Instant.now().plusSeconds(600), 100, 100));
    when(home.creations(owner, null, 24)).thenReturn(new PersonalHomeService.CreationsPage(List.of(), null, 0));
    var mvc = MockMvcBuilders.standaloneSetup(new PersonalHomeController(auth, home)).setControllerAdvice(new UserAuthErrorHandler()).build();
    mvc.perform(get("/api/user/profile/creations").param("userId", UUID.randomUUID().toString()).header("Authorization", "Bearer test"))
        .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "private, no-store"))
        .andExpect(jsonPath("$.items").isArray()).andExpect(jsonPath("$.email").doesNotExist());
    verify(home).creations(owner, null, 24);
    mvc.perform(get("/api/user/profile/creations").param("limit", "bad").header("Authorization", "Bearer test")).andExpect(status().isBadRequest());
  }
  @Test void identityValidationReturns400AndDoesNotRouteToLegacyEmailPasswordUpdate() throws Exception {
    var auth = mock(UserAuthService.class);
    when(auth.updateIdentity(eq("test"), anyString(), anyString())).thenThrow(new UserAuthService.InvalidIdentityException());
    var mvc = MockMvcBuilders.standaloneSetup(new UserAuthController(auth, mock(EmailVerificationService.class), mock(ObjectStorage.class)))
        .setControllerAdvice(new UserAuthErrorHandler()).build();
    mvc.perform(patch("/api/user/auth/profile/identity").header("Authorization", "Bearer test")
        .contentType("application/json").content("{\"nickname\":\"单\",\"biography\":\"\"}"))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    verify(auth, never()).updateProfile(anyString(), any(), any(), any());
  }
}
