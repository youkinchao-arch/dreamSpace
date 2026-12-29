package com.dreamspace.user.auth;

import static com.dreamspace.user.auth.WechatLoginConfig.*;
import com.dreamspace.user.auth.WechatFlows.Grant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class WechatAccounts {
  private final JdbcTemplate jdbc;
  private final WechatLoginConfig config;
  private final WechatFlows flows;
  private final UserAuthService auth;
  private final EmailVerificationService verification;

  WechatAccounts(JdbcTemplate jdbc, WechatLoginConfig config, WechatFlows flows,
                 UserAuthService auth, EmailVerificationService verification) {
    this.jdbc = jdbc;
    this.config = config;
    this.flows = flows;
    this.auth = auth;
    this.verification = verification;
  }

  public record Completion(boolean bindingRequired, UserAuthService.RegistrationResult session,
                           long bindingExpiresInMs) {
    @Override public String toString() { return "Completion[redacted]"; }
  }

  @Transactional
  public Completion complete(String attempt, String browser) {
    Grant grant = flows.returned(attempt,browser);
    try {
      return signIn(attempt,browser,grant);
    } catch (RuntimeException failure) {
      flows.cancel(attempt,browser);
      throw failure;
    }
  }

  public record Registration(String attempt, String email, String password, String verificationCode,
                             boolean agreementAccepted, String invitationCode) {
    @Override public String toString() { return "Registration[redacted]"; }
  }

  @Transactional
  public UserAuthService.RegistrationResult register(Registration request, String browser) {
    return withPending(request.attempt(),browser,true,grant -> {
      if (request.password() != null && request.password().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72)
        throw new UserAuthService.InvalidProfileException();
      var result = auth.register(request.email(),request.password(),request.verificationCode(),
          request.agreementAccepted(),verification,request.invitationCode());
      link(result.userId(),grant);
      return result;
    });
  }

  // Do not hold a database transaction or user lock during SMTP delivery.
  public void sendBindingCode(String attempt, String browser, String email, String password, String peer) {
    withPending(attempt,browser,false,grant -> {
      var user = existing(email,false);
      if (user == null || !auth.matchesExistingPassword(password,user.hash()))
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"账号或密码错误");
      verification.sendBinding(user.email(),peer,attempt,user.id());
      return null;
    });
  }

  @Transactional
  public UserAuthService.RegistrationResult bind(String attempt, String browser, String email,
                                                  String password, String code) {
    return withPending(attempt,browser,true,grant -> {
      var user = existing(email,true);
      if (user == null) throw new UserAuthService.VerificationCodeInvalidException();
      // A request without the one-time proof cannot be used to test a password.
      verification.consumeBinding(user.email(),code,attempt,user.id());
      if (!auth.matchesExistingPassword(password,user.hash()))
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请核对原密码后重新获取绑定验证码");
      link(user.id(),grant);
      return auth.signInWithLinkedWechat(user.id(),user.email());
    });
  }

  private record Existing(UUID id, String email, String hash) {
    @Override public String toString() { return "Existing[redacted]"; }
  }

  private Existing existing(String email, boolean lock) {
    String normalized = EmailVerificationService.normalizeEmail(email);
    var users = jdbc.query("""
        select id,email,password_hash from users where lower(email)=? and status='active'
        """ + (lock ? " for update" : ""), (rs,n) ->
        new Existing(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3)),normalized);
    return users.size() == 1 ? users.getFirst() : null;
  }

  private <T> T withPending(String attempt, String browser, boolean finish, Function<Grant,T> action) {
    Grant grant = flows.claimPending(attempt,browser);
    try {
      verifyCurrent(grant);
      // An independent authorization may already have finished while this form was open.
      if (!owners(grant).isEmpty()) throw conflict();
      T result = action.apply(grant);
      if (finish) flows.finish(attempt,browser);
      else flows.pending(attempt,browser,grant);
      return result;
    } catch (UserAuthService.AgreementRequiredException | UserAuthService.InvalidProfileException |
             UserAuthService.VerificationCodeInvalidException | UserAuthService.EmailAlreadyExistsException |
             UserAuthService.VerificationRateLimitException | UserAuthService.MailUnavailableException input) {
      // Correcting an input never extends the original authorization deadline.
      flows.pending(attempt,browser,grant);
      throw input;
    } catch (ResponseStatusException failure) {
      if (failure.getStatusCode().value() == 400) flows.pending(attempt,browser,grant);
      else flows.cancel(attempt,browser);
      throw failure;
    } catch (RuntimeException failure) {
      flows.cancel(attempt,browser);
      throw failure;
    }
  }

  private List<UUID> owners(Grant grant) {
    return jdbc.queryForList("""
        select distinct user_id from user_auth_identities
         where (provider='wechat_open' and provider_subject=?)
            or (provider='wechat_union' and provider_subject=?)
        """,UUID.class,grant.open(),grant.union());
  }

  private Completion signIn(String attempt, String browser, Grant grant) {
    verifyCurrent(grant);
    var matches = owners(grant);
    if (matches.isEmpty()) {
      return new Completion(true,null,flows.pending(attempt,browser,grant));
    }
    if (matches.size() != 1) throw conflict();
    UUID user = matches.getFirst();
    String email = active(user);
    link(user,grant);
    flows.finish(attempt,browser);
    return new Completion(false,auth.signInWithLinkedWechat(user,email),0);
  }

  private void verifyCurrent(Grant grant) {
    Application app = config.require(grant.channel(),grant.revision(),true);
    if (!app.appId().equals(grant.appId())) throw expired();
  }

  private String active(UUID user) {
    String email = jdbc.query("select email,status from users where id=? for update",
        rs -> rs.next() && "active".equals(rs.getString(2)) ? rs.getString(1) : null,user);
    if (email == null) throw inactive();
    return email;
  }

  // The owning user row is locked. Never replace a different OpenID within an application or a known UnionID.
  private void link(UUID user, Grant grant) {
    var identities = jdbc.queryForList("""
        select provider,provider_subject from user_auth_identities
        where user_id=? and provider in ('wechat_open','wechat_union')
        """,user);
    boolean openKnown = false;
    boolean unionKnown = false;
    for (var row : identities) {
      String subject = (String) row.get("provider_subject");
      if ("wechat_union".equals(row.get("provider"))) {
        if (grant.union() != null && !subject.equals(grant.union())) throw conflict();
        unionKnown = true;
      } else if (subject.startsWith(grant.appId()+":")) {
        if (!subject.equals(grant.open())) throw conflict();
        openKnown = true;
      }
    }
    if (!openKnown) claim(user,"wechat_open",grant.open());
    if (grant.union() != null && !unionKnown) claim(user,"wechat_union",grant.union());
  }

  private void claim(UUID user,String provider,String subject) {
    int created = jdbc.update("""
        insert into user_auth_identities(user_id,provider,provider_subject) values (?,?,?)
        on conflict (provider,provider_subject) do nothing
        """,user,provider,subject);
    if (created == 0 && !user.equals(jdbc.queryForObject("""
        select user_id from user_auth_identities where provider=? and provider_subject=?
        """,UUID.class,provider,subject))) throw conflict();
  }
}
