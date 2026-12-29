package com.dreamspace.user.entitlement;

import com.dreamspace.user.auth.UserAuthService;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/user/rewards")
public class RewardController {
  private final UserAuthService auth;
  private final RewardService rewards;

  public RewardController(UserAuthService auth, RewardService rewards) {
    this.auth = auth;
    this.rewards = rewards;
  }

  private UUID owner(String header) {
    if (header == null || !header.startsWith("Bearer ")) throw new UserAuthService.UnauthorizedException();
    return auth.require(header.substring(7)).userId();
  }

  private static <T> ResponseEntity<T> account(T value) {
    return ResponseEntity.ok().header("Cache-Control", "private, no-store").body(value);
  }

  @GetMapping
  public ResponseEntity<RewardService.Status> status(@RequestHeader(value="Authorization",required=false) String header) {
    return account(rewards.status(owner(header)));
  }

  @PostMapping("/checkin")
  public ResponseEntity<RewardService.Status> checkin(@RequestHeader(value="Authorization",required=false) String header) {
    return account(rewards.checkin(owner(header)));
  }

  @PostMapping("/invitation")
  public ResponseEntity<RewardService.Invitation> invitation(@RequestHeader(value="Authorization",required=false) String header) {
    return account(rewards.invitation(owner(header)));
  }
}
