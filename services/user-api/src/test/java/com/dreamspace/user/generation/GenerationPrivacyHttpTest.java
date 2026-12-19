package com.dreamspace.user.generation;

import com.dreamspace.shared.storage.ObjectStorage;
import com.dreamspace.user.auth.UserAuthErrorHandler;
import com.dreamspace.user.auth.UserAuthService;
import com.dreamspace.user.operations.InspirationController;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class GenerationPrivacyHttpTest {
  @Test void removedOrPrivatePublicImageReturns404InsteadOfLegacy500() throws Exception {
    var jdbc=mock(JdbcTemplate.class);var storage=mock(ObjectStorage.class);
    when(jdbc.queryForMap(anyString(),any(UUID.class))).thenThrow(new EmptyResultDataAccessException(1));
    var mvc=MockMvcBuilders.standaloneSetup(new InspirationController(jdbc,storage)).setControllerAdvice(new UserAuthErrorHandler()).build();
    mvc.perform(get("/api/user/inspirations/"+UUID.randomUUID()+"/image"))
      .andExpect(status().isNotFound()).andExpect(header().string("Cache-Control","no-store"));
    verifyNoInteractions(storage);
  }

  @Test void deletedTaskDownloadReturns404EvenIfInspirationRetainsTheFile() throws Exception {
    var jdbc=mock(JdbcTemplate.class);var storage=mock(ObjectStorage.class);var auth=mock(UserAuthService.class);
    when(auth.require("test")).thenReturn(new UserAuthService.Session(UUID.randomUUID(),"qa",Instant.now().plusSeconds(60),0,0));
    when(jdbc.queryForMap(anyString(),any(UUID.class),any(UUID.class))).thenThrow(new EmptyResultDataAccessException(1));
    var mvc=MockMvcBuilders.standaloneSetup(new GenerationAssetController(auth,jdbc,storage)).setControllerAdvice(new UserAuthErrorHandler()).build();
    mvc.perform(get("/api/user/generation/assets/"+UUID.randomUUID()+"/download").header("Authorization","Bearer test"))
      .andExpect(status().isNotFound());
    verifyNoInteractions(storage);
  }

  @Test void publicImageUsesNoStoreCachePolicy() throws Exception {
    var jdbc=mock(JdbcTemplate.class);var storage=mock(ObjectStorage.class);
    when(jdbc.queryForMap(anyString(),any(UUID.class))).thenReturn(java.util.Map.of("object_key","test.png","content_type","image/png"));
    when(storage.exists("test.png")).thenReturn(true);
    when(storage.get("test.png")).thenReturn(new ByteArrayInputStream(new byte[]{1,2}));
    var mvc=MockMvcBuilders.standaloneSetup(new InspirationController(jdbc,storage)).setControllerAdvice(new UserAuthErrorHandler()).build();
    mvc.perform(get("/api/user/inspirations/"+UUID.randomUUID()+"/image"))
      .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"));
  }
}
