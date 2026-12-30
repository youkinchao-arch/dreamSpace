package com.dreamspace.user.auth;

import static com.dreamspace.user.auth.WechatLoginConfig.*;
import com.dreamspace.user.auth.VerifiedIdentity.Purpose;
import com.dreamspace.user.auth.WechatFlows.Grant;
import java.util.function.Function;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class WechatAccounts {
  private final WechatLoginConfig config;
  private final WechatFlows flows;
  private final UserAuthService auth;
  private final IdentityAccounts accounts;

  WechatAccounts(WechatLoginConfig config, WechatFlows flows, UserAuthService auth, IdentityAccounts accounts) {
    this.config = config;
    this.flows = flows;
    this.auth = auth;
    this.accounts = accounts;
  }

  public record Completion(boolean bindingRequired, UserAuthService.RegistrationResult session,
                           long bindingExpiresInMs) {
    @Override public String toString() { return "Completion[redacted]"; }
  }

  @Transactional
  public Completion complete(String attempt, String browser) {
    Grant grant = flows.returned(attempt,browser);
    try {
      var session = accounts.signIn(config.verify(grant, Purpose.SIGN_IN));
      if (session.isEmpty()) return new Completion(true,null,flows.pending(attempt,browser,grant));
      flows.finish(attempt,browser);
      return new Completion(false,session.get(),0);
    } catch (RuntimeException failure) {
      flows.cancel(attempt,browser);
      throw translate(failure);
    }
  }

  public record Registration(String attempt, boolean agreementAccepted, String invitationCode) {
    @Override public String toString() { return "Registration[redacted]"; }
  }

  @Transactional
  public UserAuthService.RegistrationResult register(Registration request, String browser) {
    return withPending(request.attempt(), browser, Purpose.SIGN_IN,
        identity -> accounts.register(identity,request.agreementAccepted(),request.invitationCode()));
  }

  @Transactional
  public UserAuthService.RegistrationResult bind(String attempt, String browser, String email, String password) {
    return withPending(attempt, browser, Purpose.LINK,
        identity -> accounts.link(auth.verifyExistingAccount(email,password), identity));
  }

  private <T> T withPending(String attempt, String browser, Purpose purpose, Function<VerifiedIdentity,T> action) {
    Grant grant = flows.claimPending(attempt,browser);
    try {
      T result = action.apply(config.verify(grant,purpose));
      flows.finish(attempt,browser);
      return result;
    } catch (UserAuthService.AgreementRequiredException | UserAuthService.InvalidProfileException input) {
      flows.pending(attempt,browser,grant);
      throw input;
    } catch (ResponseStatusException failure) {
      // Correcting an input never extends the original authorization deadline.
      if (failure.getStatusCode() == HttpStatus.BAD_REQUEST) flows.pending(attempt,browser,grant);
      else flows.cancel(attempt,browser);
      throw failure;
    } catch (RuntimeException failure) {
      flows.cancel(attempt,browser);
      throw translate(failure);
    }
  }

  private RuntimeException translate(RuntimeException failure) {
    if (failure instanceof IdentityAccounts.Conflict) return conflict();
    if (failure instanceof IdentityAccounts.Inactive) return inactive();
    return failure;
  }
}
