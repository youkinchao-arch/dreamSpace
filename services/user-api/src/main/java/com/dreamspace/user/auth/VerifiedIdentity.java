package com.dreamspace.user.auth;

import java.util.List;
import java.util.Objects;

/**
 * A server-verified proof, never an HTTP request body. Verifiers consume a proof
 * for one purpose only and return opaque subjects, not codes or contact details.
 */
final class VerifiedIdentity {
  private final Method method;
  private final Purpose purpose;
  private final List<Subject> subjects;

  enum Method { WECHAT, PHONE }
  enum Purpose { SIGN_IN, LINK }

  @FunctionalInterface
  interface Verifier<P> {
    VerifiedIdentity verify(P proof, Purpose purpose);
  }

  record Subject(String provider, String scope, String value) {
    Subject {
      if (value == null || value.isBlank() || value.length() > 255
          || !value.startsWith(scope) || value.length() == scope.length())
        throw new IllegalArgumentException("Invalid identity subject");
    }
    @Override public String toString() { return "Subject[redacted]"; }
  }

  // Only these factories can choose provider names, account scopes and audit methods.
  private VerifiedIdentity(Method method, Purpose purpose, List<Subject> subjects) {
    this.method = method;
    this.purpose = Objects.requireNonNull(purpose);
    this.subjects = List.copyOf(subjects);
  }

  Method method() { return method; }
  Purpose purpose() { return purpose; }
  List<Subject> subjects() { return subjects; }

  static VerifiedIdentity wechat(WechatFlows.Grant grant, Purpose purpose) {
    var open = new Subject("wechat_open", grant.appId() + ":", grant.open());
    return new VerifiedIdentity(Method.WECHAT, purpose, grant.union() == null ? List.of(open)
        : List.of(open, new Subject("wechat_union", "", grant.union())));
  }

  // Reserved for a future SMS verifier. There is no phone endpoint or sender.
  static VerifiedIdentity phone(String opaqueSubject, Purpose purpose) {
    return new VerifiedIdentity(Method.PHONE, purpose, List.of(new Subject("phone", "", opaqueSubject)));
  }

  @Override public String toString() { return "VerifiedIdentity[redacted]"; }
}
