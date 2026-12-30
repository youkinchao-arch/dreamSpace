package com.dreamspace.user.auth;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.dreamspace.shared.storage.ObjectStorage;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class EmailLinkControllerTest {
  private static final String PATH = "/api/user/auth/profile/email";
  private static final String SEND = PATH + "/verification-codes";
  private static final String ADDRESS = "link@example.test";
  private final UserAuthService auth = mock(UserAuthService.class);
  private final SliderChallengeService slider = mock(SliderChallengeService.class);
  private final EmailVerificationService mail = mock(EmailVerificationService.class);
  private MockMvc http;

  @BeforeEach void setup() {
    http = MockMvcBuilders.standaloneSetup(new UserAuthController(auth,mail,mock(ObjectStorage.class),slider))
        .setControllerAdvice(new UserAuthErrorHandler()).build();
  }

  @Test void anonymousLinkOrSendIsRejectedBeforeAnyWork() throws Exception {
    for (String path : new String[]{PATH,SEND})
      http.perform(post(path).contentType("application/json").content("{}")).andExpect(status().isUnauthorized());
    verifyNoInteractions(slider,auth,mail);
  }

  @Test void profileMailUsesDedicatedSliderAndSession() throws Exception {
    var call = post(SEND).contentType("application/json").header("Authorization","Bearer account")
        .content("""
          {"email":"link@example.test","sliderChallengeId":"proof","sliderX":100}
          """);
    doThrow(new UserAuthService.SliderInvalidException()).doNothing().when(slider)
        .verify("email_link",ADDRESS,"proof",100);
    http.perform(call).andExpect(status().isBadRequest());
    verifyNoInteractions(auth,mail);
    http.perform(call).andExpect(status().isNoContent());
    verify(auth).sendEmailLinkCode(eq("account"),eq(ADDRESS),anyString(),same(mail));
  }

  @Test void codeMustBeTextAndOnlySuccessfulLinkReturnsAReplacementSession() throws Exception {
    var call = post(PATH).contentType("application/json").header("Authorization","Bearer account");
    http.perform(call.content("""
        {"email":"link@example.test","password":"new-password","verificationCode":123456}
        """)).andExpect(status().isBadRequest());
    verifyNoInteractions(auth,slider,mail);
    when(auth.linkEmail("account",ADDRESS,"new-password","012345",mail))
        .thenReturn(new UserAuthService.RegistrationResult(UUID.randomUUID(),ADDRESS,"new",Instant.now(),35,55));
    http.perform(call.content("""
        {"email":"link@example.test","password":"new-password","verificationCode":"012345"}
        """)).andExpect(status().isOk()).andExpect(header().string("Cache-Control","private, no-store"))
        .andExpect(jsonPath("$.token").value("new")).andExpect(jsonPath("$.creditsRemaining").value(35))
        .andExpect(jsonPath("$.password").doesNotExist()).andExpect(jsonPath("$.verificationCode").doesNotExist());
  }
}
