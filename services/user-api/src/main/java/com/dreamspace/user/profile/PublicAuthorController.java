package com.dreamspace.user.profile;

import com.dreamspace.shared.storage.ObjectStorage;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/user/authors")
public class PublicAuthorController {
  private final PublicAuthorService authors; private final ObjectStorage storage;
  public PublicAuthorController(PublicAuthorService authors,ObjectStorage storage) { this.authors=authors; this.storage=storage; }
  @GetMapping("/{id}")
  public ResponseEntity<PublicAuthorService.Author> profile(@PathVariable UUID id) {
    return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL,"no-store").body(authors.profile(id));
  }
  @GetMapping("/{id}/works")
  public ResponseEntity<PublicAuthorService.WorksPage> works(@PathVariable UUID id,
      @RequestParam(required=false) String cursor,@RequestParam(defaultValue="24") int limit) {
    return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL,"no-store").body(authors.works(id,cursor,limit));
  }
  @GetMapping("/{id}/avatar")
  public ResponseEntity<InputStreamResource> avatar(@PathVariable UUID id) {
    String key=authors.avatarKey(id);
    if (!storage.exists(key)) return ResponseEntity.notFound().header(HttpHeaders.CACHE_CONTROL,"no-store").build();
    return ResponseEntity.ok().contentType(key.endsWith(".png")?MediaType.IMAGE_PNG:MediaType.IMAGE_JPEG)
        .header(HttpHeaders.CACHE_CONTROL,"no-store").header("X-Content-Type-Options","nosniff")
        .body(new InputStreamResource(storage.get(key)));
  }
  @ExceptionHandler(ResponseStatusException.class)
  public ResponseEntity<Void> unavailable(ResponseStatusException error) {
    return ResponseEntity.status(error.getStatusCode()).header(HttpHeaders.CACHE_CONTROL,"no-store").build();
  }
  @ExceptionHandler(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
  public ResponseEntity<Void> invalid() { return ResponseEntity.badRequest().header(HttpHeaders.CACHE_CONTROL,"no-store").build(); }
}
