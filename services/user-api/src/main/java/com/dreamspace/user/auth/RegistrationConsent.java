package com.dreamspace.user.auth;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Evidence of affirmative acceptance of a specific edition, not a claim about reading time. */
final class RegistrationConsent {
  private RegistrationConsent() {}
  static final String EDITION = "2027-01-02";
  static final List<String> DOCUMENTS = List.of("terms:"+EDITION, "privacy:"+EDITION, "ai:"+EDITION);

  static void require(JsonNode accepted, JsonNode versions) {
    if (accepted == null || !accepted.isBoolean() || !accepted.booleanValue())
      throw new UserAuthService.AgreementRequiredException();
    if (versions == null || !versions.isArray() || versions.size() != DOCUMENTS.size())
      throw new VersionMismatch();
    Set<String> remaining = new HashSet<>(DOCUMENTS);
    for (var version : versions) {
      if (!version.isTextual() || !remaining.remove(version.textValue())) throw new VersionMismatch();
    }
  }

  static void record(JdbcTemplate jdbc, UUID userId) {
    for (String version : DOCUMENTS)
      jdbc.update("insert into agreement_acceptances(user_id,agreement_version) values(?,?)", userId, version);
  }

  static final class VersionMismatch extends RuntimeException {}
}
