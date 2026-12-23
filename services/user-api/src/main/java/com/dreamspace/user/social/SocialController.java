package com.dreamspace.user.social;

import com.dreamspace.user.auth.UserAuthService;
import com.dreamspace.user.profile.GalleryQuery;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/user/social")
public class SocialController {
  private final UserAuthService auth; private final SocialService social;
  public SocialController(UserAuthService auth, SocialService social) { this.auth = auth; this.social = social; }
  @GetMapping("/inspirations/{id}") public ResponseEntity<SocialService.Status> status(HttpServletRequest r,@PathVariable UUID id) { return ok(social.status(user(r),id)); }
  @PutMapping("/inspirations/{id}/like") public ResponseEntity<SocialService.Status> like(HttpServletRequest r,@PathVariable UUID id) { return ok(social.like(user(r),id,true)); }
  @DeleteMapping("/inspirations/{id}/like") public ResponseEntity<SocialService.Status> unlike(HttpServletRequest r,@PathVariable UUID id) { return ok(social.like(user(r),id,false)); }
  @PutMapping("/inspirations/{id}/favorite") public ResponseEntity<SocialService.Status> favorite(HttpServletRequest r,@PathVariable UUID id) { return ok(social.favorite(user(r),id,true)); }
  @DeleteMapping("/inspirations/{id}/favorite") public ResponseEntity<SocialService.Status> unfavorite(HttpServletRequest r,@PathVariable UUID id) { return ok(social.favorite(user(r),id,false)); }
  @GetMapping("/authors/{id}") public ResponseEntity<SocialService.FollowStatus> followStatus(HttpServletRequest r,@PathVariable UUID id) { return ok(social.followStatus(user(r),id)); }
  @PutMapping("/authors/{id}/follow") public ResponseEntity<SocialService.FollowStatus> follow(HttpServletRequest r,@PathVariable UUID id) { return ok(social.follow(user(r),id,true)); }
  @DeleteMapping("/authors/{id}/follow") public ResponseEntity<SocialService.FollowStatus> unfollow(HttpServletRequest r,@PathVariable UUID id) { return ok(social.follow(user(r),id,false)); }
  @GetMapping("/saved/{kind}")
  public ResponseEntity<SocialService.SavedPage> saved(HttpServletRequest r, @PathVariable String kind,
      @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "24") int limit,
      @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to) {
    return ok(social.saved(user(r), kind, new GalleryQuery(cursor, limit, from, to)));
  }
  @GetMapping("/published")
  public ResponseEntity<SocialService.SavedPage> published(HttpServletRequest r,
      @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "24") int limit,
      @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to) {
    return ok(social.published(user(r), new GalleryQuery(cursor, limit, from, to)));
  }
  @GetMapping("/following") public ResponseEntity<SocialService.FollowPage> following(HttpServletRequest r,@RequestParam(required=false) String cursor,@RequestParam(defaultValue="24") int limit) { return ok(social.following(user(r),cursor,limit)); }
  private UUID user(HttpServletRequest r) { String h=r.getHeader("Authorization"); if(h==null||!h.startsWith("Bearer ")) throw new UserAuthService.UnauthorizedException(); return auth.require(h.substring(7)).userId(); }
  private <T> ResponseEntity<T> ok(T value) { return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL,"private, no-store").body(value); }
  @ExceptionHandler(ResponseStatusException.class)
  public ResponseEntity<Void> invalid(ResponseStatusException error) { return ResponseEntity.status(error.getStatusCode()).header(HttpHeaders.CACHE_CONTROL,"private, no-store").build(); }
  @ExceptionHandler(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
  public ResponseEntity<Void> invalidParameter() { return ResponseEntity.badRequest().header(HttpHeaders.CACHE_CONTROL,"private, no-store").build(); }
}
