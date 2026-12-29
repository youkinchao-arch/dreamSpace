package com.dreamspace.user.generation;

import com.dreamspace.user.auth.UserAuthService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/user/generation/tags")
public class GenerationTagController {
  private final UserAuthService auth;
  private final GenerationTagService tags;

  public GenerationTagController(UserAuthService auth, GenerationTagService tags) {
    this.auth = auth;
    this.tags = tags;
  }

  @GetMapping
  public ResponseEntity<List<GenerationTagService.TagView>> suggest(HttpServletRequest request,
      @RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "20") int limit) {
    String header = request.getHeader("Authorization");
    if (header == null || !header.startsWith("Bearer ")) throw new UserAuthService.UnauthorizedException();
    auth.require(header.substring(7));
    return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(tags.suggest(q, limit));
  }
}
