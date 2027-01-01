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
    var work = new PersonalHomeService.Creation(UUID.randomUUID(), UUID.randomUUID(), null, 0,
        "碧海微光", "原始提示词", "9:16", "2K", 1, Instant.now(), false, false, "/asset",
        null, null, null, null, null, List.of(), List.of("碧海","暖光","水彩"), UUID.randomUUID(),"图片 A",12L,"image",null,null,null);
    when(home.creations(owner, new GalleryQuery(null, 24, null, null)))
        .thenReturn(new PersonalHomeService.CreationsPage(List.of(work), null, 1, false));
    var mvc = MockMvcBuilders.standaloneSetup(new PersonalHomeController(auth, home)).setControllerAdvice(new UserAuthErrorHandler()).build();
    mvc.perform(get("/api/user/profile/creations").param("userId", UUID.randomUUID().toString()).header("Authorization", "Bearer test"))
        .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "private, no-store"))
        .andExpect(jsonPath("$.items").isArray()).andExpect(jsonPath("$.timeFiltered").value(false))
        .andExpect(jsonPath("$.items[0].title").value("碧海微光"))
        .andExpect(jsonPath("$.items[0].mediaType").value("image"))
        .andExpect(jsonPath("$.items[0].modelName").value("图片 A"))
        .andExpect(jsonPath("$.items[0].taskChargedPoints").value(12))
        .andExpect(jsonPath("$.items[0].prompt").value("原始提示词"))
        .andExpect(jsonPath("$.items[0].aiTags[0]").value("碧海"))
        .andExpect(jsonPath("$.email").doesNotExist());
    verify(home).creations(owner, new GalleryQuery(null, 24, null, null));
    mvc.perform(get("/api/user/profile/creations").param("limit", "bad").header("Authorization", "Bearer test")).andExpect(status().isBadRequest());
  }
  @Test void creationsAcceptLocalDayBoundariesAsInstantsAndRejectEmptyRanges() throws Exception {
    var auth = mock(UserAuthService.class);
    var home = mock(PersonalHomeService.class);
    UUID owner = UUID.randomUUID();
    when(auth.require("test")).thenReturn(new UserAuthService.Session(owner, "user@test.invalid", Instant.now().plusSeconds(60), 1, 1));
    var query = new GalleryQuery(null, 24, Instant.parse("2026-11-01T07:00:00Z"), Instant.parse("2026-11-02T08:00:00Z"));
    when(home.creations(owner, query)).thenReturn(new PersonalHomeService.CreationsPage(List.of(), null, 0, true));
    var mvc = MockMvcBuilders.standaloneSetup(new PersonalHomeController(auth, home)).build();
    String url = "/api/user/profile/creations";
    mvc.perform(get(url).header("Authorization", "Bearer test")
            .param("from", query.from().toString()).param("to", query.to().toString()))
        .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0)).andExpect(jsonPath("$.timeFiltered").value(true));
    mvc.perform(get(url).header("Authorization", "Bearer test")
        .param("from", query.from().toString()).param("to", query.from().toString())).andExpect(status().isBadRequest());
    mvc.perform(get(url).header("Authorization", "Bearer test").param("to", "bad")).andExpect(status().isBadRequest());
    verify(home).creations(owner, query);
    verifyNoMoreInteractions(home);
  }

  @Test void identityValidationReturns400AndDoesNotRouteToLegacyEmailPasswordUpdate() throws Exception {
    var auth = mock(UserAuthService.class);
    when(auth.updateIdentity(eq("test"), anyString(), anyString())).thenThrow(new UserAuthService.InvalidIdentityException());
    var mvc = MockMvcBuilders.standaloneSetup(new UserAuthController(auth, mock(EmailVerificationService.class), mock(ObjectStorage.class), mock(SliderChallengeService.class)))
        .setControllerAdvice(new UserAuthErrorHandler()).build();
    mvc.perform(patch("/api/user/auth/profile/identity").header("Authorization", "Bearer test")
        .contentType("application/json").content("{\"nickname\":\"单\",\"biography\":\"\"}"))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    verify(auth, never()).updateProfile(anyString(), any(), any(), any());
  }
}
