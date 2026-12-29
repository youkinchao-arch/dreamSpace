package com.dreamspace.user.entitlement;

import com.dreamspace.user.auth.UserAuthErrorHandler;
import com.dreamspace.user.auth.UserAuthService;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class RewardControllerTest {
  private final UserAuthService auth = mock(UserAuthService.class);
  private final RewardService rewards = mock(RewardService.class);
  private final MockMvc http = MockMvcBuilders.standaloneSetup(new RewardController(auth,rewards))
      .setControllerAdvice(new UserAuthErrorHandler()).build();
  private static final String PATH = "/api/user/rewards";

  @Test void privateRoutesRequireActiveAccount() throws Exception {
    when(auth.require("expired")).thenThrow(new UserAuthService.UnauthorizedException());
    http.perform(get(PATH)).andExpect(status().isUnauthorized());
    http.perform(post(PATH+"/checkin").header("Authorization","Basic test")).andExpect(status().isUnauthorized());
    http.perform(post(PATH+"/invitation").header("Authorization","Bearer expired")).andExpect(status().isUnauthorized());
    verifyNoInteractions(rewards);
  }

  @Test void alwaysUsesSessionOwnerAndServerRates() throws Exception {
    var id = UUID.randomUUID();
    when(auth.require("test")).thenReturn(new UserAuthService.Session(id,"test",Instant.now().plusSeconds(60),0,0));
    var today = LocalDate.of(2026,12,29);
    when(rewards.status(id)).thenReturn(new RewardService.Status(today,20,0,0,5));
    when(rewards.checkin(id)).thenReturn(new RewardService.Status(today,20,0,20,25));
    when(rewards.invitation(id)).thenReturn(new RewardService.Invitation("ABCDEFGH3456",0));
    http.perform(get(PATH).header("Authorization","Bearer test"))
        .andExpect(status().isOk()).andExpect(header().string("Cache-Control","private, no-store"))
        .andExpect(jsonPath("$.creditsRemaining").value(5))
        .andExpect(jsonPath("$.checkinPoints").value(20)).andExpect(jsonPath("$.invitePoints").value(0))
        .andExpect(jsonPath("$.receivedToday").value(0)).andExpect(jsonPath("$.code").doesNotExist());
    http.perform(post(PATH+"/checkin").param("userId",UUID.randomUUID().toString()).param("points","999")
        .header("Authorization","Bearer test")).andExpect(status().isOk())
        .andExpect(header().string("Cache-Control","private, no-store")).andExpect(jsonPath("$.receivedToday").value(20))
        .andExpect(jsonPath("$.creditsRemaining").value(25));
    http.perform(post(PATH+"/invitation").header("Authorization","Bearer test"))
        .andExpect(status().isOk()).andExpect(header().string("Cache-Control","private, no-store"))
        .andExpect(jsonPath("$.code").value("ABCDEFGH3456")).andExpect(jsonPath("$.userId").doesNotExist());
    verify(rewards).checkin(id);
    verify(rewards).invitation(id);
  }
}
