package com.dreamspace.user.social;

import com.dreamspace.user.auth.UserAuthErrorHandler;
import com.dreamspace.user.auth.UserAuthService;
import com.dreamspace.user.profile.GalleryQuery;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class SocialHttpTest {
  @Test void socialWritesRequireCurrentSession() throws Exception {
    var auth=mock(UserAuthService.class); var social=mock(SocialService.class); var mvc=MockMvcBuilders.standaloneSetup(new SocialController(auth,social)).setControllerAdvice(new UserAuthErrorHandler()).build();
    mvc.perform(put("/api/user/social/inspirations/"+UUID.randomUUID()+"/like")).andExpect(status().isUnauthorized()); verifyNoInteractions(social);
  }
  @Test void authenticatedStatusUsesSessionOwnerAndIsPrivateNoStore() throws Exception {
    UUID user=UUID.randomUUID(), inspiration=UUID.randomUUID(); var auth=mock(UserAuthService.class); var social=mock(SocialService.class);
    when(auth.require("token")).thenReturn(new UserAuthService.Session(user,"user@test.invalid",Instant.now().plusSeconds(60),1,1)); when(social.status(user,inspiration)).thenReturn(new SocialService.Status(inspiration,3,2,true,false));
    var mvc=MockMvcBuilders.standaloneSetup(new SocialController(auth,social)).setControllerAdvice(new UserAuthErrorHandler()).build();
    mvc.perform(get("/api/user/social/inspirations/"+inspiration).header("Authorization","Bearer token")).andExpect(status().isOk()).andExpect(header().string("Cache-Control","private, no-store")).andExpect(jsonPath("$.liked").value(true)); verify(social).status(user,inspiration);
  }
  @Test void listTotalsArePrivateAndRestrictedToTheCurrentAccountAndRequestedDates() throws Exception {
    var auth = mock(UserAuthService.class);
    var social = mock(SocialService.class);
    var mvc = MockMvcBuilders.standaloneSetup(new SocialController(auth, social))
        .setControllerAdvice(new UserAuthErrorHandler()).build();
    UUID owner = UUID.randomUUID();
    when(auth.require("test")).thenReturn(new UserAuthService.Session(owner, "user@test.invalid", Instant.now().plusSeconds(60), 1, 1));
    var range = new GalleryQuery("cursor", 24, Instant.parse("2026-03-08T08:00:00Z"), Instant.parse("2026-03-09T07:00:00Z"));
    var page = new SocialService.SavedPage(List.of(), null, 31);
    when(social.published(owner, range)).thenReturn(page);
    when(social.saved(owner, "liked", range)).thenReturn(page);
    when(social.saved(owner, "favorites", range)).thenReturn(page);
    for (String path : List.of("published", "saved/liked", "saved/favorites")) {
      String url = "/api/user/social/" + path;
      mvc.perform(get(url)).andExpect(status().isUnauthorized());
      mvc.perform(get(url).header("Authorization", "Bearer test").param("userId", UUID.randomUUID().toString())
              .param("cursor", "cursor").param("from", range.from().toString()).param("to", range.to().toString()))
          .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "private, no-store"))
          .andExpect(jsonPath("$.total").value(31)).andExpect(jsonPath("$.items").isArray());
      mvc.perform(get(url).header("Authorization", "Bearer test").param("from", "invalid")).andExpect(status().isBadRequest());
      mvc.perform(get(url).header("Authorization", "Bearer test").param("from", range.to().toString())
          .param("to", range.from().toString())).andExpect(status().isBadRequest());
    }
    verify(social).published(owner, range);
    verify(social).saved(owner, "liked", range);
    verify(social).saved(owner, "favorites", range);
    verifyNoMoreInteractions(social);
  }
}
