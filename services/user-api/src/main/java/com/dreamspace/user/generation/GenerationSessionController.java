package com.dreamspace.user.generation;

import com.dreamspace.user.auth.UserAuthService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/user/generation/sessions")
public class GenerationSessionController {
  private final UserAuthService auth;
  private final GenerationSessionService sessions;
  public GenerationSessionController(UserAuthService auth, GenerationSessionService sessions) { this.auth=auth; this.sessions=sessions; }
  private UUID user(String header) {
    if (header == null || !header.startsWith("Bearer ")) throw new UserAuthService.UnauthorizedException();
    return auth.require(header.substring(7)).userId();
  }
  @PostMapping("/restore")
  public Object restore(@RequestHeader(value="Authorization", required=false) String header, @RequestBody List<GenerationSessionService.LegacySession> groups) { return sessions.restore(user(header),groups); }
  @PatchMapping("/{id}")
  public void rename(@RequestHeader(value="Authorization", required=false) String header,@PathVariable UUID id,@RequestBody Map<String,String> body) { sessions.rename(user(header),id,body.get("name")); }
  @DeleteMapping("/{id}")
  public void delete(@RequestHeader(value="Authorization", required=false) String header,@PathVariable UUID id) { sessions.delete(user(header),id); }
}
