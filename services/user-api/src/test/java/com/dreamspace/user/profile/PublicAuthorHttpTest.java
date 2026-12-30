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

  @Test void sharedInspirationIsPublicUncachedAndUnavailableResponsesAreIndistinguishable() throws Exception {
    var service = mock(PublicAuthorService.class);
    var id = UUID.randomUUID();
    var mvc = MockMvcBuilders.standaloneSetup(new com.dreamspace.user.operations.InspirationController(
        mock(org.springframework.jdbc.core.JdbcTemplate.class),mock(ObjectStorage.class),service))
        .setControllerAdvice(new UserAuthErrorHandler()).build();
    when(service.inspirationDetail(eq(id),any())).thenReturn(java.util.Map.of("id",id,"public_prompt","可见"))
        .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND,"hidden"));
    String path = "/api/user/inspirations/" + id;
    mvc.perform(get(path)).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
        .andExpect(jsonPath("$.public_prompt").value("可见")).andExpect(jsonPath("$.object_key").doesNotExist());
    mvc.perform(get(path)).andExpect(status().isNotFound()).andExpect(content().string(""))
        .andExpect(header().string("Cache-Control","no-store"));
    mvc.perform(get("/api/user/inspirations/bad-id")).andExpect(status().isBadRequest());
  }

  @Test void discoveryEndpointsExposeStablePageAndPublicTagSuggestions() throws Exception {
    var service=mock(PublicAuthorService.class); var id=UUID.randomUUID();
    when(service.inspirationFeed("design", "design", "poster", null, 24)).thenReturn(
        new PublicAuthorService.InspirationPage(List.of(java.util.Map.of("id",id,"title","公开海报","category","设计",
            "tags",List.of(java.util.Map.of("slug","design","name","设计")))),"next"));
    when(service.inspirationTagSuggestions("design","des",12)).thenReturn(List.of(java.util.Map.of("id",id,"slug","design","name","设计")));
    var mvc=MockMvcBuilders.standaloneSetup(new com.dreamspace.user.operations.InspirationController(mock(org.springframework.jdbc.core.JdbcTemplate.class),mock(ObjectStorage.class),service))
        .setControllerAdvice(new UserAuthErrorHandler()).build();
    mvc.perform(get("/api/user/inspirations/feed").param("category","design").param("tag","design").param("q","poster").param("limit","24"))
        .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
        .andExpect(jsonPath("$.items[0].category").value("设计"))
        .andExpect(jsonPath("$.items[0].tags[0].slug").value("design"))
        .andExpect(jsonPath("$.nextCursor").value("next"));
    mvc.perform(get("/api/user/inspirations/tags").param("category","design").param("q","des").param("limit","12"))
        .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
        .andExpect(jsonPath("$[0].slug").value("design"));
    when(service.inspirationTagSuggestions("design","＃海报",12)).thenReturn(
        List.of(java.util.Map.of("source","ai","name","复古海报")));
    mvc.perform(get("/api/user/inspirations/tags").param("category","design").param("q","＃海报"))
        .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
        .andExpect(jsonPath("$[0].name").value("复古海报")).andExpect(jsonPath("$[0].source").value("ai"))
        .andExpect(jsonPath("$[0].id").doesNotExist()).andExpect(jsonPath("$[0].slug").doesNotExist());
    for (String endpoint : List.of("feed", "tags")) {
      mvc.perform(get("/api/user/inspirations/" + endpoint).param("limit", "bad"))
          .andExpect(status().isBadRequest()).andExpect(header().string("Cache-Control","no-store"));
    }
    verify(service).inspirationFeed("design","design","poster",null,24);
    verify(service).inspirationTagSuggestions("design","des",12);
  }
}
