package com.dreamspace.user.auth;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.dreamspace.shared.storage.ObjectStorage;
import java.io.ByteArrayInputStream;
import java.util.Base64;
import java.util.Random;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class SliderChallengeServiceTest {
  @Test void artworkContainsOnlySizedRasterImagesAndMatchesTheMissingPiece() throws Exception {
    for (int x : new int[]{64, 154, 260}) {
      var art = SliderArtwork.render(new Random(x), x);
      var bg = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(art.background())));
      var piece = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(art.piece())));
      assertEquals(320, bg.getWidth());
      assertEquals(52, piece.getWidth());
      assertEquals(164, bg.getHeight());
      assertEquals(bg.getHeight(), piece.getHeight());
      assertTrue(piece.getColorModel().hasAlpha());
      int changed = 0;
      for (int i=0; i<piece.getWidth(); i++) for (int j=0; j<bg.getHeight(); j++) {
        int pixel = piece.getRGB(i,j);
        if ((pixel >>> 24) == 255 && pixel != bg.getRGB(x+i,j)) changed++;
      }
      assertTrue(changed > 1100);
    }
  }

  @Test void rejectsUnknownPurposeMalformedBindingOrMissingProofBeforeUsingRedis() {
    var redis = mock(StringRedisTemplate.class);
    var slider = new SliderChallengeService(redis);
    assertThrows(UserAuthService.SliderInvalidException.class, () -> slider.create("admin","x","ip"));
    assertThrows(UserAuthService.SliderInvalidException.class, () -> slider.create("login","  ","ip"));
    assertThrows(UserAuthService.SliderInvalidException.class, () -> slider.create("login","x".repeat(321),"ip"));
    assertThrows(UserAuthService.InvalidProfileException.class, () -> slider.create("verification_code","bad","ip"));
    assertThrows(UserAuthService.InvalidProfileException.class, () -> slider.create("wechat_binding","bad","ip"));
    assertThrows(UserAuthService.SliderInvalidException.class, () -> slider.verify("login","x","rate:peer",1));
    verifyNoInteractions(redis);
  }

  @Test void neitherLoginNorMailCanProceedWithoutProof() throws Exception {
    var auth = mock(UserAuthService.class);
    var mail = mock(EmailVerificationService.class);
    var controller = new UserAuthController(auth, mail, mock(ObjectStorage.class),
        new SliderChallengeService(mock(StringRedisTemplate.class)));
    var mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new UserAuthErrorHandler()).build();
    mvc.perform(post("/api/user/auth/login").contentType("application/json").content("""
        {"username":"test","password":"example"}
        """)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.messageKey").value("errors.sliderInvalid"));
    mvc.perform(post("/api/user/auth/verification-codes").contentType("application/json").content("""
        {"email":"sample@example.org"}
        """)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.messageKey").value("errors.sliderInvalid"));
    for (String action : new String[]{"login", "verification-codes", "slider-challenges"}) {
      mvc.perform(post("/api/user/auth/" + action).contentType("application/json").content("{"))
          .andExpect(status().isBadRequest()).andExpect(jsonPath("$.messageKey").value("errors.invalidRequest"));
    }
    verifyNoInteractions(auth,mail);
  }

  @Test void rateAndUnavailableResponsesAreExplicitAndNeverIssueSessions() throws Exception {
    var auth = mock(UserAuthService.class);
    var mail = mock(EmailVerificationService.class);
    var slider = mock(SliderChallengeService.class);
    when(slider.create(eq("login"),eq("test"),anyString()))
        .thenThrow(new UserAuthService.SliderRateLimitException(32))
        .thenThrow(new UserAuthService.SliderUnavailableException());
    var controller = new UserAuthController(auth,mail,mock(ObjectStorage.class),slider);
    var mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new UserAuthErrorHandler()).build();
    var issue = post("/api/user/auth/slider-challenges").contentType("application/json").content("""
        {"purpose":"login","binding":"test"}
        """);
    mvc.perform(issue).andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After","32"))
        .andExpect(jsonPath("$.messageKey").value("errors.sliderRateLimited"));
    mvc.perform(issue).andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.messageKey").value("errors.sliderUnavailable"));
    verifyNoInteractions(auth,mail);
  }
}
