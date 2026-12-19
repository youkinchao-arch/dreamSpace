package com.dreamspace.user.entitlement;

import com.dreamspace.user.auth.UserAuthService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/user/entitlements")
public class RedemptionController {
  private final UserAuthService auth; private final RedemptionService service;
  public RedemptionController(UserAuthService auth, RedemptionService service) { this.auth=auth; this.service=service; }
  @PostMapping("/redeem") @ResponseStatus(HttpStatus.OK)
  public RedemptionService.Result redeem(HttpServletRequest request, @RequestBody Request body) {
    String h=request.getHeader("Authorization"); if(h==null||!h.startsWith("Bearer ")) throw new UserAuthService.UnauthorizedException();
    return service.redeem(auth.require(h.substring(7)).userId(), body == null ? null : body.code());
  }
  public record Request(String code) {}
}
