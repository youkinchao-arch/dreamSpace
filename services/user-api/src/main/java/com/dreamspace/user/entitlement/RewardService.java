package com.dreamspace.user.entitlement;

import com.dreamspace.user.auth.UserAuthService;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class RewardService {
  private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
  private static final Instant CUTOFF = Instant.parse("2099-12-31T15:59:59Z");
  private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  private final SecureRandom random = new SecureRandom();
  private final JdbcTemplate jdbc;
  private final Clock clock;

  @Autowired public RewardService(JdbcTemplate jdbc) { this(jdbc, Clock.systemUTC()); }
  RewardService(JdbcTemplate jdbc, Clock clock) { this.jdbc = jdbc; this.clock = clock; }

  public record Status(LocalDate businessDate, int checkinPoints, int invitePoints, int receivedToday, long creditsRemaining) {}
  public record Invitation(String code, int invitePoints) {}
  private record Settings(int checkin, int invite, long revision) {}
  private record Moment(LocalDate day, Timestamp time, boolean expired) {
    Moment(Instant now) { this(now.atZone(BUSINESS_ZONE).toLocalDate(), Timestamp.from(now.truncatedTo(java.time.temporal.ChronoUnit.MICROS)), !now.isBefore(CUTOFF)); }
  }

  private Settings lockedSettings() {
    return jdbc.queryForObject("select checkin_points,invite_points,revision from system_reward_settings where singleton for share", (rs, n) -> new Settings(rs.getInt(1),rs.getInt(2),rs.getLong(3)));
  }

  private int received(UUID userId, LocalDate date) {
    return jdbc.queryForObject("""
        select coalesce(max(points),0) from credit_rewards
        where user_id=? and kind='daily_checkin' and business_date=?
        """, Integer.class, userId, date);
  }

  private long lockAccount(UUID userId) {
    var users = jdbc.queryForList("""
        select ca.available_points from credit_accounts ca join users u on u.id=ca.user_id
        where ca.user_id=? and u.status='active' for share of u for update of ca
        """, Long.class, userId);
    if (users.isEmpty()) throw new UserAuthService.UnauthorizedException();
    return users.getFirst();
  }

  private Status snapshot(Settings policy, Moment at, int received, long available) {
    return new Status(at.day, at.expired ? 0 : policy.checkin, at.expired ? 0 : policy.invite, received, available);
  }

  @Transactional(readOnly=true)
  public Status status(UUID userId) {
    var at = new Moment(clock.instant());
    return jdbc.queryForObject("""
        select s.checkin_points,s.invite_points,s.revision,coalesce(r.points,0) as received_today, ca.available_points
        from system_reward_settings s join credit_accounts ca on ca.user_id=?
        left join credit_rewards r
          on r.user_id=ca.user_id and r.kind='daily_checkin' and r.business_date=?
        where s.singleton
        """, (rs,n) -> snapshot(new Settings(rs.getInt(1),rs.getInt(2),rs.getLong(3)), at, rs.getInt(4), rs.getLong(5)), userId,at.day);
  }

  @Transactional
  public Status checkin(UUID userId) {
    long available = lockAccount(userId);
    var policy = lockedSettings();
    var at = new Moment(clock.instant());
    int points = received(userId, at.day);
    // A zero rate cannot consume today's opportunity if rewards resume later today.
    if (points == 0 && policy.checkin > 0 && !at.expired) {
      points = policy.checkin;
      record(userId, null, points, policy.revision, at);
      available += points;
    }
    return snapshot(policy, at, points, available);
  }

  @Transactional
  public Invitation invitation(UUID userId) {
    lockAccount(userId);
    var policy = lockedSettings();
    int amount = clock.instant().isBefore(CUTOFF) ? policy.invite : 0;
    var codes = jdbc.queryForList("select code from invitation_codes where user_id=?", String.class, userId);
    if (!codes.isEmpty()) return new Invitation(codes.getFirst(), amount);
    for (int attempt=0; attempt<5; attempt++) {
      var code = new StringBuilder(12);
      for (int i=0; i<12; i++) code.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
      if (jdbc.update("insert into invitation_codes(user_id,code) values(?,?) on conflict (code) do nothing",
          userId, code.toString()) == 1) return new Invitation(code.toString(), amount);
    }
    throw new IllegalStateException("No invitation code available");
  }

  // Resolve the optional code for either registration method. Never return inviter details to guests.
  @Transactional(propagation=Propagation.MANDATORY)
  public UUID inviter(String raw, String normalizedEmail) {
    if (raw == null || raw.isBlank()) return null;
    String code = raw.strip().toUpperCase(Locale.ROOT);
    if (!code.matches("[A-Z0-9]{12}")) throw invalid();
    var matches = jdbc.queryForList("""
        select u.id from invitation_codes c join users u on u.id=c.user_id
        join credit_accounts a on a.user_id=u.id
        where c.code=? and u.status='active' and (?::text is null or lower(u.email) is distinct from ?) for share of u
        """, UUID.class, code, normalizedEmail, normalizedEmail);
    if (matches.isEmpty()) throw invalid();
    return matches.getFirst();
  }

  private ResponseStatusException invalid() {
    return new ResponseStatusException(HttpStatus.BAD_REQUEST, "邀请码无效，请修改或清空后继续");
  }

  // Only called by the verified registration transaction for its newly inserted account.
  @Transactional(propagation=Propagation.MANDATORY)
  public void onRegistration(UUID inviter, UUID registered) {
    if (inviter == null) return;
    if (inviter.equals(registered)) throw invalid();
    lockAccount(inviter);
    var policy = lockedSettings();
    var at = new Moment(clock.instant());
    record(inviter, registered, at.expired ? 0 : policy.invite, policy.revision, at);
  }

  private void record(UUID userId, UUID invited, int points, long revision, Moment at) {
    String kind = invited == null ? "daily_checkin" : "invite_reward";
    String key = invited == null ? "checkin:" + userId + ":" + at.day : "invitation:" + invited;
    UUID transaction = null, grant = null;
    if (points > 0) {
      transaction = jdbc.queryForObject("""
          insert into credit_transactions(user_id,type,points,idempotency_key,created_at)
          values(?,?,?,?,?) returning id
          """, UUID.class, userId, kind, points, key, at.time);
      grant = jdbc.queryForObject("""
          insert into credit_grants(user_id,granted_points,source,source_transaction_id,created_at)
          values(?,?,'reward',?,?) returning id
          """, UUID.class, userId, points, transaction, at.time);
      if (jdbc.update("update credit_accounts set available_points=available_points+?,updated_at=? where user_id=?",
          points, at.time, userId) != 1) throw new UserAuthService.CreditsUnavailableException();
    }
    jdbc.update("""
        insert into credit_rewards(user_id,kind,business_date,invited_user_id,settings_revision,points,
          transaction_id,grant_id,created_at) values(?,?,?,?,?,?,?,?,?)
        """, userId,kind,at.day,invited,revision,points,transaction,grant,at.time);
  }
}
