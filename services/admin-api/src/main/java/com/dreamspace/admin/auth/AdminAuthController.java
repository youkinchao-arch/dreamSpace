package com.dreamspace.admin.auth;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/auth")
public class AdminAuthController {
  private final AdminAuthService auth;
  public AdminAuthController(AdminAuthService auth){this.auth=auth;}
  @PostMapping("/login") public AdminAuthService.LoginResult login(@RequestBody LoginRequest r){return auth.login(r.employeeNo(),r.password());}
  @GetMapping("/me") public AdminAuthService.Session me(HttpServletRequest r){return auth.require(token(r));}
  @PostMapping("/logout") public ResponseEntity<Void> logout(HttpServletRequest r){auth.logout(token(r));return ResponseEntity.noContent().build();}
  private String token(HttpServletRequest r){String h=r.getHeader("Authorization");if(h==null||!h.startsWith("Bearer "))throw new AdminAuthService.UnauthorizedException();return h.substring(7);}
  public record LoginRequest(String employeeNo,String password){}
}
