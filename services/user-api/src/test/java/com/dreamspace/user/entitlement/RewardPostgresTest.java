package com.dreamspace.user.entitlement;

import com.dreamspace.shared.credits.GenerationSettlementService;
import com.dreamspace.user.auth.EmailVerificationService;
import com.dreamspace.user.auth.UserAuthService;
import com.dreamspace.user.generation.GenerationTaskService;
import com.dreamspace.user.generation.ImagePricingService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="DS_POSTGRES_TEST",matches="true")
class RewardPostgresTest {
  private JdbcTemplate root, jdbc;
  private String schema;
  private TransactionTemplate tx;
  private UUID user;
  private RewardService rewards;
  private UserAuthService auth;
  private EmailVerificationService email;
  private StringRedisTemplate redis;

  @BeforeEach @SuppressWarnings("unchecked") void setup() throws Exception {
    String url = System.getenv().getOrDefault("DS_TEST_DATABASE_URL","jdbc:postgresql://127.0.0.1:5432/dreamspace_dev");
    String name = System.getenv().getOrDefault("DS_TEST_DATABASE_USER","wing");
    String password = System.getenv().getOrDefault("DS_TEST_DATABASE_PASSWORD","");
    root = new JdbcTemplate(new DriverManagerDataSource(url,name,password));
    schema = "ds_reward_test_" + UUID.randomUUID().toString().replace("-","");
    root.execute("create schema " + schema);
    var ds = new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema,name,password);
    jdbc = new JdbcTemplate(ds);
    tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
    Path path = Path.of("").toAbsolutePath();
    while (!Files.isDirectory(path.resolve("database/migrations"))) path=path.getParent();
    try (var files=Files.list(path.resolve("database/migrations"))) {
      var order = Comparator.comparingInt((Path p) -> Integer.parseInt(p.getFileName().toString().split("__")[0].substring(1)));
      for (Path sql : files.filter(p -> p.toString().endsWith(".sql")).sorted(order).toList())
        jdbc.execute(Files.readString(sql).replace("CREATE EXTENSION IF NOT EXISTS pgcrypto;",""));
    }
    user = account();
    rewards = new RewardService(jdbc);
    email = mock(EmailVerificationService.class);
    redis = mock(StringRedisTemplate.class);
    HashOperations<String,Object,Object> hashes = mock(HashOperations.class);
    when(redis.opsForHash()).thenReturn(hashes);
    when(redis.expire(anyString(),any(Duration.class))).thenReturn(true);
    auth = new UserAuthService("unused","unused-password",user,600,redis,jdbc,rewards);
  }
  @AfterEach void cleanup() {
    if (schema != null && schema.matches("ds_reward_test_[0-9a-f]{32}")) root.execute("drop schema " + schema + " cascade");
  }
  private UUID account() {
    UUID id = UUID.randomUUID();
    jdbc.update("insert into users(id,email,password_hash) values(?,?,'test')",id,id+"@example.test");
    jdbc.update("insert into credit_accounts(user_id) values(?)",id);
    return id;
  }
  private long number(String sql,Object... args) { return jdbc.queryForObject(sql,Long.class,args); }
  private long balance(UUID id) { return number("select available_points from credit_accounts where user_id=?",id); }
  private RewardService at(String time) { return new RewardService(jdbc,Clock.fixed(Instant.parse(time),ZoneOffset.UTC)); }
  private String code() { return tx.execute(s -> rewards.invitation(user)).code(); }
  private UserAuthService.RegistrationResult register(String address, String code) {
    return tx.execute(s -> auth.register(address,"valid-password","123456",true,email,code));
  }

  @Test void concurrentCheckinsAndInvitationsReturnOneCreditAndOneStableCode() throws Exception {
    var start = new CountDownLatch(1);
    try (var pool = Executors.newFixedThreadPool(8)) {
      var results = new ArrayList<Future<String>>();
      for (int i=0; i<12; i++) results.add(pool.submit(() -> {
        start.await();
        assertEquals(20,tx.execute(s -> rewards.checkin(user)).receivedToday());
        return code();
      }));
      start.countDown();
      var codes = new HashSet<String>();
      for (var result : results) codes.add(result.get(12,TimeUnit.SECONDS));
      assertEquals(Set.of(code()),codes);
      assertTrue(code().matches("[A-Z0-9]{12}"));
    }
    assertEquals(20,balance(user));
    for (String table : List.of("credit_rewards","credit_transactions","credit_grants","invitation_codes"))
      assertEquals(1,number("select count(*) from "+table));
    assertEquals(0,number("select count(*) from subscriptions"));
    assertEquals(20,rewards.status(user).creditsRemaining());
    assertEquals(20,tx.execute(s -> rewards.checkin(user)).creditsRemaining());
    assertEquals(1,number("select count(*) from credit_rewards where expires_at='2099-12-31 23:59:59+08'"));
  }

  @Test void businessMidnightPausedResumeAndHistoricalAmounts() {
    var yesterday = at("2026-06-29T15:59:59.999999999Z");
    var today = at("2026-06-29T16:00:00Z");
    assertEquals(LocalDate.of(2026,6,29),tx.execute(s -> yesterday.checkin(user)).businessDate());
    assertEquals(LocalDate.of(2026,6,30),today.status(user).businessDate());
    assertEquals(0,today.status(user).receivedToday());
    jdbc.update("update system_reward_settings set checkin_points=0,revision=2");
    assertEquals(0,tx.execute(s -> today.checkin(user)).receivedToday());
    jdbc.update("update system_reward_settings set checkin_points=100000,revision=3");
    assertEquals(100000,tx.execute(s -> today.checkin(user)).receivedToday());
    assertEquals(20,tx.execute(s -> yesterday.checkin(user)).receivedToday());
    assertEquals(100020,balance(user));
    assertEquals(1,number("select count(*) from credit_rewards where settings_revision=3 and points=100000"));
    assertEquals(0,tx.execute(s -> at("2099-12-31T15:59:59Z").checkin(user)).receivedToday());
    assertEquals(2,number("select count(*) from credit_rewards"));
  }

  @Test void signupOnlyRewardsInviterAndAllowsCorrectionBeforeConsumingCode() {
    String code = code();
    for (String invalid:List.of("BAD","000000000000","   "+code+"extra")) {
      assertThrows(ResponseStatusException.class, () -> register("new@example.test",invalid));
    }
    verifyNoInteractions(email);
    var signup = register("New@Example.test"," "+code.toLowerCase(Locale.ROOT)+" ");
    assertEquals(0,balance(signup.userId()));
    assertEquals(50,balance(user));
    assertThrows(UserAuthService.EmailAlreadyExistsException.class, () -> register("new@example.test",code));
    assertThrows(UserAuthService.EmailAlreadyExistsException.class, () -> register(user+"@example.test",code));
    verify(email,times(1)).verifyAndConsume("new@example.test","123456");
    assertThrows(ResponseStatusException.class, () -> tx.executeWithoutResult(s -> rewards.onRegistration(user,user)));
    var other = account();
    assertThrows(DataIntegrityViolationException.class, () -> tx.executeWithoutResult(s -> rewards.onRegistration(other,signup.userId())));
    assertEquals(0,balance(other));
    register("clear@example.test"," ");
    register("empty@example.test",null);
    jdbc.update("update system_reward_settings set invite_points=0,revision=2");
    var paused = register("paused@example.test",code);
    assertEquals(1,number("select count(*) from credit_rewards where invited_user_id=? and points=0 and grant_id is null and transaction_id is null",paused.userId()));
    jdbc.update("update system_reward_settings set invite_points=32,revision=3");
    register("again@example.test",code);
    assertEquals(82,balance(user));
    assertEquals(82,rewards.status(user).creditsRemaining());
    assertEquals(102,tx.execute(s -> rewards.checkin(user)).creditsRemaining());
    assertEquals(102,tx.execute(s -> rewards.checkin(user)).creditsRemaining());
    assertEquals(2,number("select count(*) from credit_transactions where type='invite_reward'"));
    assertEquals(102,number("select sum(granted_points) from credit_grants where source='reward' and subscription_id is null"));
  }

  @Test void bannedOrUnverifiedSignupCannotReceiveOrTriggerRewards() {
    String code = code();
    doThrow(new UserAuthService.VerificationCodeInvalidException()).when(email).verifyAndConsume(any(),any());
    assertThrows(UserAuthService.VerificationCodeInvalidException.class,() -> register("bad@example.test",code));
    jdbc.update("update users set status='banned' where id=?",user);
    assertThrows(ResponseStatusException.class,() -> register("blocked@example.test",code));
    assertThrows(UserAuthService.UnauthorizedException.class,() -> tx.execute(s -> rewards.checkin(user)));
    assertThrows(UserAuthService.UnauthorizedException.class,() -> tx.execute(s -> rewards.invitation(user)));
    assertEquals(0,number("select count(*) from credit_rewards"));
    assertEquals(0,balance(user));
  }

  @Test void databaseAndSessionFailuresRollbackUserAccountGrantsAndLedger() {
    var code = code();
    jdbc.execute("alter table credit_rewards add constraint fail_award check(points=0)");
    assertThrows(DataIntegrityViolationException.class, () -> register("failed@example.test",code));
    assertThrows(DataIntegrityViolationException.class, () -> tx.execute(s -> rewards.checkin(user)));
    jdbc.execute("alter table credit_rewards drop constraint fail_award");
    when(redis.expire(anyString(),any(Duration.class))).thenReturn(false);
    assertThrows(IllegalStateException.class,() -> register("missed@example.test",code));
    assertEquals(0,number("select count(*) from users where email='missed@example.test'"));
    when(redis.expire(anyString(),any(Duration.class))).thenThrow(new IllegalStateException("test outage"));
    assertThrows(IllegalStateException.class,() -> register("retry@example.test",code));
    verify(redis,times(2)).delete(startsWith("dreamspace:user:session:"));
    for (String table : List.of("credit_rewards","credit_transactions","credit_grants"))
      assertEquals(0,number("select count(*) from "+table));
    assertEquals(0,balance(user));
    assertEquals(0,number("select count(*) from users where email in ('failed@example.test','retry@example.test')"));
  }

  @Test void concurrentRegistrationOfOneAddressHasOneRecipientAndOneSession() throws Exception {
    var barrier = new CyclicBarrier(2);
    doAnswer(i -> { barrier.await(6,TimeUnit.SECONDS); return null; }).when(email).verifyAndConsume(any(),any());
    String a = code();
    var other = account();
    String b = tx.execute(s -> rewards.invitation(other)).code();
    try (var pool=Executors.newFixedThreadPool(2)) {
      List<Future<Boolean>> attempts = new ArrayList<>();
      for (var c : List.of(a,b)) attempts.add(pool.submit(() -> {
        try { register("shared@example.test",c); return true; }
        catch (UserAuthService.EmailAlreadyExistsException expected) { return false; }
      }));
      assertNotEquals(attempts.get(0).get(12,TimeUnit.SECONDS),attempts.get(1).get(12,TimeUnit.SECONDS));
    }
    assertEquals(50,balance(user)+balance(other));
    assertEquals(1,number("select count(*) from credit_rewards"));
    assertEquals(1,number("select count(*) from users where email='shared@example.test'"));
  }

  @Test void configurationWriterAndAwardKeepTheSameCommittedVersionAndValue() throws Exception {
    var locked = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    try (var pool=Executors.newFixedThreadPool(2)) {
      var saving = pool.submit(() -> tx.executeWithoutResult(s -> {
        jdbc.update("update system_reward_settings set checkin_points=78, revision=2");
        locked.countDown();
        try { assertTrue(release.await(6,TimeUnit.SECONDS)); }
        catch (InterruptedException e) { throw new AssertionError(e); }
      }));
      assertTrue(locked.await(6,TimeUnit.SECONDS));
      var checking = pool.submit(() -> tx.execute(s -> rewards.checkin(user)));
      try { assertThrows(TimeoutException.class,() -> checking.get(200,TimeUnit.MILLISECONDS)); }
      finally { release.countDown(); }
      saving.get(5,TimeUnit.SECONDS);
      assertEquals(78,checking.get(5,TimeUnit.SECONDS).receivedToday());
    }
    assertEquals(1,number("select count(*) from credit_rewards where settings_revision=2 and points=78"));
    assertEquals(78,balance(user));
  }

  @Test void generationConsumesRewardsInArrivalOrderWithOtherGrantsAndReleasesRejectedImages() {
    var pricing = new ImagePricingService(jdbc);
    var tasks = new GenerationTaskService(jdbc,new ObjectMapper(),pricing);
    var settlement = new GenerationSettlementService(jdbc);
    jdbc.update("insert into credit_grants(user_id,granted_points,source,created_at) values(?,5,'admin_recharge',now()-interval '1 hour')",user);
    tx.execute(s -> rewards.checkin(user));
    jdbc.update("insert into credit_grants(user_id,granted_points,source) values(?,15,'refund')",user);
    jdbc.update("update credit_accounts set available_points=available_points+20 where user_id=?",user);
    var input = new GenerationTaskService.CreateTask("poster","1:1","2K",3,null,null,pricing.current().version());
    var task = tx.execute(s -> tasks.create(user,"mixed",input));
    assertEquals(10,balance(user));
    assertEquals(30,number("select frozen_points from credit_accounts where user_id=?",user));
    assertEquals(task.id(),tx.execute(s -> tasks.create(user,"mixed",input)).id());
    for (int i=0; i<3; i++) jdbc.update("insert into generation_assets(task_id,asset_index,object_key,review_status) values(?,?,?,?)",
        task.id(),i,"test/"+i,i==2?"rejected":"approved");
    jdbc.update("update generation_tasks set status='reviewing' where id=?",task.id());
    settlement.settleReviewed(task.id());
    settlement.settleReviewed(task.id());
    assertEquals(20,balance(user));
    assertEquals(5,number("select consumed_points from credit_grants where source='admin_recharge'"));
    assertEquals(15,number("select consumed_points from credit_grants where source='reward'"));
    assertEquals(0,number("select consumed_points from credit_grants where source='refund'"));
    var failed = tx.execute(s -> tasks.create(user,"no-images",new GenerationTaskService.CreateTask("poster","1:1","2K",2,null,null,null)));
    settlement.fail(failed.id());
    settlement.fail(failed.id());
    assertEquals(20,balance(user));
    assertEquals(0,number("select frozen_points from credit_accounts where user_id=?",user));
    assertThrows(DataIntegrityViolationException.class,() -> jdbc.update("update credit_grants set refund_held_points=1 where source='reward'"));
  }
}
