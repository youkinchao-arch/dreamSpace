package com.dreamspace.user.auth;

import com.dreamspace.user.auth.UserAuthService.RegistrationResult;
import com.dreamspace.user.auth.VerifiedIdentity.Purpose;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Each operation joins the transaction that consumes the provider authorization. */
@Service
@Transactional(propagation = Propagation.MANDATORY)
class IdentityAccounts {
  private final JdbcTemplate jdbc;
  private final UserAuthService auth;

  IdentityAccounts(JdbcTemplate jdbc, UserAuthService auth) {
    this.jdbc = jdbc;
    this.auth = auth;
  }

  static class Conflict extends RuntimeException {}
  static class Inactive extends RuntimeException {}

  private UUID owner(VerifiedIdentity identity) {
    UUID owner = null;
    for (var subject : identity.subjects()) {
      var matches = jdbc.queryForList("""
          select user_id from user_auth_identities where provider=? and provider_subject=?
          """, UUID.class, subject.provider(), subject.value());
      if (matches.isEmpty()) continue;
      if (owner != null && !owner.equals(matches.getFirst())) throw new Conflict();
      owner = matches.getFirst();
    }
    return owner;
  }

  Optional<RegistrationResult> signIn(VerifiedIdentity identity) {
    if (identity.purpose() != Purpose.SIGN_IN) throw new Conflict();
    UUID id = owner(identity);
    if (id == null) return Optional.empty();
    return Optional.of(linkAndSignIn(id, identity));
  }

  RegistrationResult register(VerifiedIdentity identity, boolean agreed, String invitation) {
    if (identity.purpose() != Purpose.SIGN_IN || owner(identity) != null) throw new Conflict();
    UUID id = auth.createExternalAccount(agreed, invitation);
    attach(id, identity, "register");
    return auth.issueSession(id, null, true);
  }

  RegistrationResult link(UUID authenticatedUser, VerifiedIdentity identity) {
    if (identity.purpose() != Purpose.LINK || owner(identity) != null) throw new Conflict();
    return linkAndSignIn(authenticatedUser, identity);
  }

  private RegistrationResult linkAndSignIn(UUID id, VerifiedIdentity identity) {
    var rows = jdbc.queryForList("select email,status from users where id=? for update", id);
    if (rows.isEmpty() || !"active".equals(rows.getFirst().get("status"))) throw new Inactive();
    attach(id, identity, "link");
    return auth.issueSession(id, (String) rows.getFirst().get("email"), false);
  }

  // The owning account is new or locked. Never overwrite a different identity
  // in the same scope. The provider/subject unique key arbitrates concurrent owners.
  private void attach(UUID user, VerifiedIdentity identity, String action) {
    boolean changed = false;
    for (var subject : identity.subjects()) {
      var existing = jdbc.queryForList("""
          select provider_subject from user_auth_identities where user_id=? and provider=?
          """, String.class, user, subject.provider());
      boolean known = false;
      for (String value : existing) {
        if (!value.startsWith(subject.scope())) continue;
        if (!value.equals(subject.value())) throw new Conflict();
        known = true;
      }
      if (known) continue;
      if (jdbc.update("""
          insert into user_auth_identities(user_id,provider,provider_subject) values (?,?,?)
          on conflict (provider,provider_subject) do nothing
          """, user, subject.provider(), subject.value()) != 1) throw new Conflict();
      changed = true;
    }
    if (changed) auth.auditIdentity(user, identity.method().name().toLowerCase(java.util.Locale.ROOT), action);
  }
}
