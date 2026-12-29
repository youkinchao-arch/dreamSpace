package com.dreamspace.admin.settings;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/admin/system-settings/rewards")
public class RewardSettingsAdminController {
  private final JdbcTemplate jdbc;
  public RewardSettingsAdminController(JdbcTemplate jdbc) { this.jdbc = jdbc; }

  public record Input(@JsonDeserialize(using=PricingIntegerDeserializer.Revision.class) Long version,
                      @JsonDeserialize(using=PricingIntegerDeserializer.class) Integer checkinPoints,
                      @JsonDeserialize(using=PricingIntegerDeserializer.class) Integer invitePoints) {}
  public record Settings(long version, int checkinPoints, int invitePoints, String updatedBy, Instant updatedAt) {}

  private Settings read(boolean lock) {
    return jdbc.queryForObject("""
        select revision,checkin_points,invite_points,updated_by,updated_at
        from system_reward_settings where singleton
        """ + (lock ? " for update" : ""), (rs,n) -> new Settings(rs.getLong(1),rs.getInt(2),rs.getInt(3),
        rs.getString(4),rs.getTimestamp(5).toInstant()));
  }

  private static boolean valid(Integer amount) { return amount != null && amount >= 0 && amount <= 100000; }
  private ResponseEntity<Settings> response(Settings value) {
    return ResponseEntity.ok().header("Cache-Control","private, no-store").body(value);
  }

  @GetMapping public ResponseEntity<Settings> get() { return response(read(false)); }

  @PutMapping @Transactional
  public ResponseEntity<Settings> save(@RequestBody Input input,
      @RequestAttribute("dreamspace.admin.employeeNo") String actor) {
    if (input == null || input.version == null || input.version < 1 || !valid(input.checkinPoints) || !valid(input.invitePoints))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请输入 0 至 100000 的整数点数，并提供当前版本");
    var before = read(true);
    if (before.checkinPoints == input.checkinPoints && before.invitePoints == input.invitePoints) return response(before);
    if (before.version != input.version)
      throw new ResponseStatusException(HttpStatus.CONFLICT,"奖励点数已由其他管理员修改，请刷新后再保存");
    jdbc.update("""
        update system_reward_settings set checkin_points=?,invite_points=?,revision=revision+1,
          updated_at=clock_timestamp(),updated_by=? where singleton
        """,input.checkinPoints,input.invitePoints,actor);
    var after = read(false);
    jdbc.update("""
        insert into reward_setting_audits(revision,changed_by,before_checkin,after_checkin,before_invite,after_invite)
        values(?,?,?,?,?,?)
        """,after.version,actor,before.checkinPoints,after.checkinPoints,before.invitePoints,after.invitePoints);
    return response(after);
  }
}
