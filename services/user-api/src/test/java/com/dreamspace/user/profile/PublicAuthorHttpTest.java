package com.dreamspace.user.profile;

import com.dreamspace.shared.storage.ObjectStorage;
import com.dreamspace.user.auth.UserAuthErrorHandler;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PublicAuthorHttpTest {
  @Test void anonymousProfileAndWorksExposeOnlyPublicIdentityAndNoAccountOrTaskFields() throws Exception {
    UUID id=UUID.randomUUID();var service=mock(PublicAuthorService.class);var storage=mock(ObjectStorage.class);
    when(service.profile(id)).thenReturn(new PublicAuthorService.Author(id,"创作者","公开简介",null,0,0,0));when(service.works(id,null,24)).thenReturn(new PublicAuthorService.WorksPage(List.of(),null,0));
    var mvc=MockMvcBuilders.standaloneSetup(new PublicAuthorController(service,storage)).setControllerAdvice(new UserAuthErrorHandler()).build();
    mvc.perform(get("/api/user/authors/"+id)).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
      .andExpect(jsonPath("$.nickname").value("创作者")).andExpect(jsonPath("$.email").doesNotExist()).andExpect(jsonPath("$.availablePoints").doesNotExist()).andExpect(jsonPath("$.userId").doesNotExist());
    mvc.perform(get("/api/user/authors/"+id+"/works").param("userId",UUID.randomUUID().toString())).andExpect(status().isOk()).andExpect(jsonPath("$.items").isArray());verify(service).works(id,null,24);
  }
  @Test void invalidUuidAndUnknownAuthorAre400And404RatherThanGlobal500() throws Exception {
    var service=mock(PublicAuthorService.class);when(service.profile(any())).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND));
    var mvc=MockMvcBuilders.standaloneSetup(new PublicAuthorController(service,mock(ObjectStorage.class))).setControllerAdvice(new UserAuthErrorHandler()).build();
    mvc.perform(get("/api/user/authors/bad-id")).andExpect(status().isBadRequest());mvc.perform(get("/api/user/authors/"+UUID.randomUUID())).andExpect(status().isNotFound());
    mvc.perform(get("/api/user/authors/"+UUID.randomUUID()+"/works").param("limit","bad")).andExpect(status().isBadRequest());
  }
  @Test void publicAvatarIsNoStoreAndMissingFileReturns404() throws Exception {
    UUID id=UUID.randomUUID();var service=mock(PublicAuthorService.class);var storage=mock(ObjectStorage.class);when(service.avatarKey(id)).thenReturn("private-key.png");
    var mvc=MockMvcBuilders.standaloneSetup(new PublicAuthorController(service,storage)).setControllerAdvice(new UserAuthErrorHandler()).build();
    mvc.perform(get("/api/user/authors/"+id+"/avatar")).andExpect(status().isNotFound());
    when(storage.exists("private-key.png")).thenReturn(true);when(storage.get("private-key.png")).thenReturn(new ByteArrayInputStream(new byte[]{1,2}));
    mvc.perform(get("/api/user/authors/"+id+"/avatar")).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(header().string("X-Content-Type-Options","nosniff")).andExpect(content().contentType("image/png"));
  }
}
