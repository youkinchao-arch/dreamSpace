package com.dreamspace.user.profile;

import com.dreamspace.user.auth.UserAuthService;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/user/profile")
public class PersonalHomeController {
  private final UserAuthService auth;
  private final PersonalHomeService home;
  public PersonalHomeController(UserAuthService auth, PersonalHomeService home) { this.auth = auth; this.home = home; }

  @GetMapping("/creations")
  public ResponseEntity<PersonalHomeService.CreationsPage> creations(HttpServletRequest request,
      @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "24") int limit,
      @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to) {
    String header = request.getHeader("Authorization");
    if (header == null || !header.startsWith("Bearer ")) throw new UserAuthService.UnauthorizedException();
    var user = auth.require(header.substring(7));
    return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "private, no-store")
        .body(home.creations(user.userId(), new GalleryQuery(cursor, limit, from, to)));
  }

  @ExceptionHandler(ResponseStatusException.class)
  public ResponseEntity<Void> invalid(ResponseStatusException error) {
    return ResponseEntity.status(error.getStatusCode()).header(HttpHeaders.CACHE_CONTROL, "no-store").build();
  }
  @ExceptionHandler(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
  public ResponseEntity<Void> invalidParameter() { return ResponseEntity.badRequest().build(); }
}
