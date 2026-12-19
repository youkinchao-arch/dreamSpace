package com.dreamspace.user.social;

import com.dreamspace.user.auth.UserAuthErrorHandler;
import com.dreamspace.user.auth.UserAuthService;
import java.time.Instant;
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
}
