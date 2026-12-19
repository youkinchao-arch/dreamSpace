package com.dreamspace.user.generation;

import com.dreamspace.user.auth.UserAuthService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/user/generation")
public class GenerationOptionsController {
  private final UserAuthService auth;
  private final GenerationOptionsService options;

  public GenerationOptionsController(UserAuthService auth, GenerationOptionsService options) {
    this.auth = auth;
    this.options = options;
  }

  @GetMapping("/options")
  public GenerationOptionsService.GenerationOptions options(HttpServletRequest request) {
    auth.require(token(request));
    return options.getAvailableOptions();
  }

  private String token(HttpServletRequest request) {
    String header = request.getHeader("Authorization");
    if (header == null || !header.startsWith("Bearer ")) throw new UserAuthService.UnauthorizedException();
    return header.substring(7);
  }
}
