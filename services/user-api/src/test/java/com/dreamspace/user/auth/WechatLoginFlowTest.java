package com.dreamspace.user.auth;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.dreamspace.shared.security.CredentialCipher;
import com.dreamspace.user.auth.WechatFlows.Grant;
import com.dreamspace.user.auth.WechatFlows.Start;
import com.dreamspace.user.entitlement.RewardService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Two independent application objects share only an isolated PostgreSQL schema and temporary Redis.
 *  The WeChat token response is supplied locally. No traffic leaves the test. */
@EnabledIfEnvironmentVariable(named="DS_POSTGRES_TEST",matches="true")
@EnabledIfEnvironmentVariable(named="DS_REDIS_TEST",matches="true")
class WechatLoginFlowTest {
  private static Process server;
  private static LettuceConnectionFactory factory;
  private static StringRedisTemplate redis;

  @BeforeAll static void temporaryServer(@TempDir Path dir) throws Exception {
    int port;
    try (var socket = new ServerSocket(0)) { port = socket.getLocalPort(); }
    server = new ProcessBuilder(System.getenv().getOrDefault("DS_REDIS_SERVER", "redis-server"),
        "--port", Integer.toString(port), "--bind", "127.0.0.1", "--save", "", "--appendonly", "no",
        "--dir", dir.toString()).redirectErrorStream(true).redirectOutput(dir.resolve("redis.log").toFile()).start();
    factory = new LettuceConnectionFactory("127.0.0.1", port);
    factory.afterPropertiesSet();
    redis = new StringRedisTemplate(factory);
    for (int i = 0; i < 100 && server.isAlive(); i++) {
      try (var connection = factory.getConnection()) {
        if ("PONG".equals(connection.ping())) return;
      } catch (RuntimeException starting) { Thread.sleep(50); }
    }
    fail("Temporary Redis did not start");
  }

  @AfterAll static void closeServer() throws InterruptedException {
    if (factory != null) factory.destroy();
    if (server != null) {
      server.destroy();
      if (!server.waitFor(2, TimeUnit.SECONDS)) server.destroyForcibly();
    }
  }

  private static final String ORIGIN = "https://example.test";
  private static final String WEB = "wx1111111111111111";
  private static final String SERVICE = "wx2222222222222222";
  private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);
  private static final String SECRET = "app-credential-test-only";
  private final AtomicInteger calls = new AtomicInteger();
  private final ObjectMapper json = new ObjectMapper();
  private JdbcTemplate root, jdbc;
  private TransactionTemplate tx;
  private String schema;
  private WechatLoginConfig config;
  private WechatFlows a, b;
  private WechatAccounts accounts;
  private UserAuthService auth;
  private EmailVerificationService verification;

  @BeforeEach void setup() throws Exception {
    String url = System.getenv("DS_TEST_DATABASE_URL");
    assertNotNull(url,"This suite requires a disposable database");
    String name = System.getenv("DS_TEST_DATABASE_USER"), password = System.getenv("DS_TEST_DATABASE_PASSWORD");
    root = new JdbcTemplate(new DriverManagerDataSource(url,name,password));
    schema = "ds_wx_flow_" + UUID.randomUUID().toString().replace("-","");
    root.execute("create schema " + schema);
    var ds = new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema,name,password);
    jdbc = new JdbcTemplate(ds);
    tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
    Path path = Path.of("").toAbsolutePath();
    while (!Files.isDirectory(path.resolve("database/migrations"))) path = path.getParent();
    try (var files = Files.list(path.resolve("database/migrations"))) {
      var order = Comparator.comparingInt((Path p) -> Integer.parseInt(p.getFileName().toString().split("__")[0].substring(1)));
      for (Path sql : files.filter(p -> p.toString().endsWith(".sql")).sorted(order).toList())
        jdbc.execute(Files.readString(sql).replace("CREATE EXTENSION IF NOT EXISTS pgcrypto;",""));
    }
    config = new WechatLoginConfig(jdbc,KEY,"",ORIGIN);
    a = node();
    b = node();
    auth = new UserAuthService("unused","unused-password",UUID.randomUUID(),600,redis,jdbc,new RewardService(jdbc));
    verification = org.mockito.Mockito.mock(EmailVerificationService.class);
    accounts = new WechatAccounts(jdbc,config,b,auth,verification);
  }

  @AfterEach void cleanup() {
    if (schema != null && schema.matches("ds_wx_flow_[0-9a-f]{32}")) root.execute("drop schema " + schema + " cascade");
  }

  private WechatFlows node() {
    return new WechatFlows(redis,json,config,new WechatOAuthClient(json,uri -> {
      calls.incrementAndGet();
      assertEquals("api.weixin.qq.com",uri.getHost());
      assertTrue(uri.getRawQuery().contains("secret="+SECRET+"&"));
      if (uri.getQuery().contains("code=offline&")) throw new IOException("test only");
      String union = uri.getQuery().contains("code=local&") ? "" :
          ",\"unionid\":\"" + (uri.getQuery().contains("code=changed&") ? "other-union" : "union-a") + "\"";
      String open = uri.getQuery().contains("code=other&") ? "another-open" : "open-a";
      return ("{\"access_token\":\"test-returned-token\",\"openid\":\""+open+"\""+union+"}").getBytes(StandardCharsets.UTF_8);
    }));
  }

  private void enable() {
    var cipher = new CredentialCipher(KEY);
    jdbc.update("""
        update system_wechat_login_settings set enabled=true,revision=revision+1,
        website_app_id=?,website_secret_encrypted=?,service_app_id=?,service_secret_encrypted=?
        """,WEB,cipher.encrypt(SECRET),SERVICE,cipher.encrypt(SECRET));
  }

  private Start start(String channel) { return a.start(channel,false,schema,null); }
  private Start authorized(String channel, String code) {
    var flow = start(channel);
    b.callback(flow.attempt(),flow.browser(),code);
    return flow;
  }
  private Grant proof(String channel, String code) {
    var flow = authorized(channel,code);
    return a.returned(flow.attempt(),flow.browser());
  }
  private UserAuthService.RegistrationResult complete(Start flow) {
    var result = tx.execute(s -> accounts.complete(flow.attempt(),flow.browser()));
    assertEquals(result.session() == null,result.bindingRequired());
    if (result.bindingRequired()) {
      assertTrue(result.bindingExpiresInMs() > 0 && result.bindingExpiresInMs() <= WechatFlows.FINISH.toMillis());
    } else {
      assertEquals(0,result.bindingExpiresInMs());
    }
    return result.session();
  }
  private int count(String table) { return jdbc.queryForObject("select count(*) from "+table,Integer.class); }
  private void reject(int status,Runnable action) {
    assertEquals(status,assertThrows(ResponseStatusException.class,action::run).getStatusCode().value());
  }
  private UUID user() {
    UUID id = UUID.randomUUID();
    jdbc.update("insert into users(id,email,password_hash) values(?,?,'test')",id,id+"@example.test");
    jdbc.update("insert into credit_accounts(user_id,available_points) values(?,70)",id);
    return id;
  }

  private static final String PASSWORD = "local-only-binding";
  private UUID existing() {
    UUID id = user();
    jdbc.update("update users set password_hash=? where id=?",
        new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(4).encode(PASSWORD),id);
    return id;
  }
  private UserAuthService.RegistrationResult bind(Start flow, UUID user, String password, String code) {
    return tx.execute(s -> accounts.bind(flow.attempt(),flow.browser(),user+"@example.test",password,code));
  }

  // Keep the actual mail throttling, per-attempt proof and Redis consumption. Only SMTP is replaced.
  private java.util.concurrent.atomic.AtomicReference<String> captureMail() {
    var sent = new java.util.concurrent.atomic.AtomicReference<String>();
    verification = spy(new EmailVerificationService(jdbc,redis,KEY,"","Test"));
    doAnswer(call -> { sent.set(call.getArgument(1)); return null; })
        .when(verification).sendMail(anyString(),anyString(),anyBoolean());
    accounts = new WechatAccounts(jdbc,config,b,auth,verification);
    return sent;
  }

  @Test void existingAccountProvesPasswordAndDedicatedMailWithoutCreatingASecondAccountOrReward() {
    enable();
    var mail = captureMail();
    var user = existing();
    String email = user+"@example.test";
    var before = redis.keys(UserAuthService.SESSION_PREFIX+"*");
    var keys = redis.keys(WechatFlows.PREFIX+"*");
    var flow = beginRegistration("website");
    String key = onlyNewKey("flow",keys);
    redis.expire(key,java.time.Duration.ofSeconds(45));
    reject(400,()->accounts.sendBindingCode(flow.attempt(),flow.browser(),email,"wrong",schema));
    reject(400,()->accounts.sendBindingCode(flow.attempt(),flow.browser(),"absent@example.test",PASSWORD,schema));
    reject(410,()->accounts.sendBindingCode(flow.attempt(),"0".repeat(32),email,PASSWORD,schema));
    assertNull(mail.get());
    assertThrows(UserAuthService.EmailAlreadyExistsException.class,()->verification.send(email,schema));
    accounts.sendBindingCode(flow.attempt(),flow.browser()," "+email.toUpperCase()+" ",PASSWORD,schema);
    String code = mail.get();
    assertTrue(code.matches("[0-9]{6}"));
    verify(verification).sendMail(email,code,true);
    assertEquals(before,redis.keys(UserAuthService.SESSION_PREFIX+"*"));
    assertEquals(0,count("user_auth_identities"));
    assertThrows(UserAuthService.VerificationRateLimitException.class,
        ()->accounts.sendBindingCode(flow.attempt(),flow.browser(),email,PASSWORD,schema));
    assertThrows(UserAuthService.VerificationCodeInvalidException.class,()->verification.verifyAndConsume(email,code));
    assertThrows(UserAuthService.VerificationCodeInvalidException.class,
        ()->verification.consumeBinding(email,code,flow.attempt(),UUID.randomUUID()));
    var other = beginRegistration("service");
    assertThrows(UserAuthService.VerificationCodeInvalidException.class,()->bind(other,user,PASSWORD,code));
    assertThrows(UserAuthService.VerificationCodeInvalidException.class,
        ()->bind(flow,user,PASSWORD,code.equals("111111")?"222222":"111111"));
    assertTrue(redis.getExpire(key)>0 && redis.getExpire(key)<=45);
    var result = bind(flow,user,PASSWORD,code);
    assertEquals(user,auth.require(result.token()).userId());
    assertEquals(70,result.creditsRemaining());
    assertFalse(redis.opsForHash().hasKey(UserAuthService.SESSION_PREFIX+result.token(),"agreementVersion"));
    assertFalse(redis.hasKey(key));
    reject(410,()->bind(flow,user,PASSWORD,code));
    reject(409,()->bind(other,user,PASSWORD,code));
    assertEquals(user,complete(authorized("service","ok")).userId());
    assertEquals(1,count("users"));
    assertEquals(1,count("credit_accounts"));
    assertEquals(3,count("user_auth_identities"));
    assertEquals(0,count("credit_transactions"));
    assertEquals(0,count("credit_rewards"));
    assertEquals(0,count("invitation_codes"));
  }

  @Test void expiredCodeWrongUserAndRegistrationProofNeverAuthorizeBinding() {
    enable();
    var mail = captureMail();
    UUID user = existing(), second = existing();
    var flow = beginRegistration("website");
    String email = user+"@example.test";
    String fresh = UUID.randomUUID()+"@example.test";
    verification.send(fresh,schema);
    String signupCode = mail.get();
    assertThrows(UserAuthService.VerificationCodeInvalidException.class,
        ()->verification.consumeBinding(fresh,signupCode,flow.attempt(),user));
    verification.verifyAndConsume(fresh,signupCode);
    var old=redis.keys(WechatFlows.PREFIX+"*");
    accounts.sendBindingCode(flow.attempt(),flow.browser(),email,PASSWORD,schema);
    String key=onlyNewKey("binding-code",old);
    assertFalse(key.contains(email) || key.contains(flow.attempt()));
    assertTrue(redis.getExpire(key)>0 && redis.getExpire(key)<=600);
    String code=mail.get();
    assertThrows(UserAuthService.VerificationCodeInvalidException.class,()->bind(flow,second,PASSWORD,code));
    String wrong=code.equals("111111")?"222222":"111111";
    for (int i=0;i<5;i++) assertThrows(UserAuthService.VerificationCodeInvalidException.class,
        ()->bind(flow,user,PASSWORD,wrong));
    assertThrows(UserAuthService.VerificationCodeInvalidException.class,()->bind(flow,user,PASSWORD,code));
    assertFalse(redis.hasKey(key));
    assertEquals(0,count("user_auth_identities"));
    assertEquals(0,count("credit_rewards"));
  }

  @Test void passwordStatusAndSettingsAreCheckedAgainAndMailFailureIsRetryable() {
    enable();
    var mail = captureMail();
    UUID user = existing();
    String email = user+"@example.test";
    var flow = beginRegistration("website");
    var proofs = redis.keys(WechatFlows.PREFIX+"binding-code:*");
    // Fail at delivery, after Redis has reserved the cooldown and written the code.
    doThrow(new UserAuthService.MailUnavailableException())
        .doAnswer(call -> { mail.set(call.getArgument(1)); return null; })
        .when(verification).sendMail(eq(email),anyString(),eq(true));
    assertThrows(UserAuthService.MailUnavailableException.class,
        ()->accounts.sendBindingCode(flow.attempt(),flow.browser(),email,PASSWORD,schema));
    assertEquals(proofs,redis.keys(WechatFlows.PREFIX+"binding-code:*"));
    assertFalse(redis.hasKey("dreamspace:user:email-verification:cooldown:"+email));
    accounts.sendBindingCode(flow.attempt(),flow.browser(),email,PASSWORD,schema);
    String code=mail.get();
    assertNotNull(code);
    verify(verification,times(2)).sendMail(eq(email),anyString(),eq(true));
    jdbc.update("update users set status='banned' where id=?",user);
    assertThrows(UserAuthService.VerificationCodeInvalidException.class,()->bind(flow,user,PASSWORD,code));
    jdbc.update("update users set status='active',password_hash=? where id=?",
        new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(4).encode("changed"),user);
    reject(400,()->bind(flow,user,PASSWORD,code));
    assertThrows(UserAuthService.VerificationCodeInvalidException.class,()->bind(flow,user,"changed",code));
    enable();
    reject(410,()->bind(flow,user,"changed",code));
    assertEquals(0,count("user_auth_identities"));
    assertEquals(0,count("credit_transactions"));
  }

  @Test void concurrentBindsUseOneProofAndCannotReplaceAnotherProviderIdentity() throws Exception {
    enable();
    var mail = captureMail();
    UUID user = existing();
    var flow = beginRegistration("website");
    accounts.sendBindingCode(flow.attempt(),flow.browser(),user+"@example.test",PASSWORD,schema);
    try (var pool=Executors.newFixedThreadPool(6)) {
      var futures=IntStream.range(0,12).mapToObj(i->pool.submit(()->{
        try { assertEquals(user,bind(flow,user,PASSWORD,mail.get()).userId()); return 1; }
        catch (ResponseStatusException expired) { assertEquals(410,expired.getStatusCode().value()); return 0; }
      })).toList();
      int accepted=0;
      for (var f:futures) accepted+=f.get(15,TimeUnit.SECONDS);
      assertEquals(1,accepted);
    }
    reject(409,()->complete(authorized("website","changed")));
    assertEquals(1,count("users"));
    assertEquals(2,count("user_auth_identities"));
    assertEquals(0,count("credit_rewards"));
  }

  @Test void verifiedCredentialsCannotReplaceAnExistingWechatAccount() {
    enable();
    var mail = captureMail();
    UUID user = existing();
    Grant original = proof("website","other");
    identity(user,"wechat_open",original.open());
    var sessions = redis.keys(UserAuthService.SESSION_PREFIX+"*");
    var flow = beginRegistration("website");
    accounts.sendBindingCode(flow.attempt(),flow.browser(),user+"@example.test",PASSWORD,schema);
    reject(409,()->bind(flow,user,PASSWORD,mail.get()));
    reject(410,()->bind(flow,user,PASSWORD,mail.get()));
    assertEquals(List.of(original.open()),jdbc.queryForList(
        "select provider_subject from user_auth_identities where user_id=?",String.class,user));
    assertEquals(sessions,redis.keys(UserAuthService.SESSION_PREFIX+"*"));
    assertEquals(0,count("credit_rewards"));
    assertEquals(0,count("credit_transactions"));
  }

  @Test void cancellationOrFailedIdentityWriteRollsBackExistingAccountLinkAndSession() {
    enable();
    UUID user = existing();
    String email = user+"@example.test";
    var before = redis.keys(UserAuthService.SESSION_PREFIX+"*");
    var cancelled = beginRegistration("website");
    doAnswer(invocation -> { a.cancel(cancelled.attempt(),cancelled.browser()); return null; })
        .when(verification).consumeBinding(email,"111111",cancelled.attempt(),user);
    reject(410,()->bind(cancelled,user,PASSWORD,"111111"));
    var failed = beginRegistration("service");
    jdbc.execute("alter table user_auth_identities add constraint no_write check(provider <> 'wechat_union')");
    assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
        ()->bind(failed,user,PASSWORD,"111111"));
    reject(410,()->bind(failed,user,PASSWORD,"111111"));
    assertEquals(1,count("users"));
    assertEquals(0,count("user_auth_identities"));
    assertEquals(0,count("credit_transactions"));
    assertEquals(before,redis.keys(UserAuthService.SESSION_PREFIX+"*"));
  }
  private void identity(UUID user,String provider,String subject) {
    jdbc.update("insert into user_auth_identities(user_id,provider,provider_subject) values(?,?,?)",user,provider,subject);
  }
  private String onlyNewKey(String stage,Set<String> existing) {
    var keys = redis.keys(WechatFlows.PREFIX+stage+":*");
    keys.removeAll(existing);
    assertEquals(1,keys.size());
    return keys.iterator().next();
  }

  @Test void defaultOffAndChannelCredentialsRespectKeyringAndTrustedOrigin() {
    var off = new WechatLoginConfig.Options(false,false);
    assertEquals(off,config.options());
    reject(503,()->start("website"));
    reject(400,()->start("invalid"));
    enable();
    var both = new WechatLoginConfig.Options(true,true);
    assertEquals(both,config.options());
    assertEquals(off,new WechatLoginConfig(jdbc,KEY,"","").options());
    assertEquals(off,new WechatLoginConfig(jdbc,"","",ORIGIN).options());
    String replacement = Base64.getEncoder().encodeToString("1".repeat(32).getBytes(StandardCharsets.UTF_8));
    assertEquals(both,new WechatLoginConfig(jdbc,replacement,KEY,ORIGIN).options());
    jdbc.update("update system_wechat_login_settings set website_secret_encrypted='unreadable'");
    assertEquals(new WechatLoginConfig.Options(false,true),config.options());
    reject(503,()->start("website"));
    assertTrue(start("service").url().contains("scope=snsapi_userinfo"));
    assertEquals(0,calls.get());
  }

  @Test void browserAndTabMustMatchAndOnlyShortLivedFingerprintsSurvive() {
    enable();
    var old = redis.keys(WechatFlows.PREFIX+"*");
    var start = start("website");
    assertFalse(start.url().contains(SECRET));
    assertFalse(start.url().contains(start.browser()));
    String request = onlyNewKey("flow",old);
    assertTrue(redis.getExpire(request) > 0 && redis.getExpire(request) <= 300);
    reject(410,()->b.callback(start.attempt(),null,"valid"));
    reject(410,()->b.callback(start.attempt(),"0".repeat(32),"valid"));
    assertEquals(0,calls.get());
    b.callback(start.attempt(),start.browser(),"valid");
    assertTrue(redis.opsForValue().get(request).startsWith("returned:"));
    reject(410,()->a.returned("0".repeat(32),start.browser()));
    reject(410,()->a.returned(start.attempt(),"0".repeat(32)));
    String returned = onlyNewKey("flow",old);
    assertEquals(request,returned);
    String value = redis.opsForValue().get(returned);
    for (String excluded : List.of("open-a","union-a",SECRET,"test-returned-token",start.browser(),start.attempt()))
      assertFalse(value.contains(excluded));
    assertNull(complete(start));
    reject(410,()->complete(start));
    String pending = onlyNewKey("flow",old);
    assertTrue(redis.opsForValue().get(pending).startsWith("pending:"));
    assertTrue(redis.getExpire(pending) > 0 && redis.getExpire(pending) <= 600);
    b.cancel(start.attempt(),start.browser());
    assertFalse(redis.hasKey(pending));
    assertEquals(0,count("users"));
    assertEquals(0,count("user_auth_identities"));
  }

  @Test void twoTabsKeepIndependentOneTimeAuthorizationsWithOneBrowserCookie() {
    enable();
    Start first = start("website");
    Start second = b.start("service",true,schema,first.browser());
    assertNotEquals(first.attempt(),second.attempt());
    assertEquals(first.browser(),second.browser());
    Start otherBrowser = b.start("website",false,schema,"not-a-browser-id");
    assertNotEquals("not-a-browser-id",otherBrowser.browser());
    assertNotEquals(first.browser(),otherBrowser.browser());
    reject(410,()->b.callback(first.attempt(),otherBrowser.browser(),"ok"));
    b.callback(first.attempt(),second.browser(),"ok");
    a.callback(second.attempt(),first.browser(),"local");
    a.cancel(second.attempt(),second.browser());
    reject(410,()->complete(second));
    assertNull(complete(first));
    assertEquals(2,calls.get());
    assertEquals(0,count("user_auth_identities"));
  }

  @Test void concurrentCallbacksAndCompletionsAreEachConsumedExactlyOnce() throws Exception {
    enable();
    Grant grant = proof("website","ok");
    UUID user = user();
    identity(user,"wechat_open",grant.open());
    calls.set(0);
    var start = start("website");
    try (var pool = Executors.newFixedThreadPool(6)) {
      for (boolean callback : List.of(true,false)) {
        var futures = IntStream.range(0,12).mapToObj(i -> pool.submit(() -> {
          try {
            if (callback) (i%2==0 ? a : b).callback(start.attempt(),start.browser(),"ok");
            else assertEquals(user,complete(start).userId());
            return 1;
          } catch (ResponseStatusException expired) {
            assertEquals(410,expired.getStatusCode().value());
            return 0;
          }
        })).toList();
        int accepted = 0;
        for (var future : futures) accepted += future.get(10,TimeUnit.SECONDS);
        assertEquals(1,accepted);
      }
    }
    assertEquals(1,calls.get());
    assertEquals(2,count("user_auth_identities"));
  }

  @Test void cancellationExpirationAndNetworkFailureCannotBeRetriedWithSameState() {
    enable();
    for (String denied : List.of("","authdeny")) {
      var start = start("service");
      assertThrows(WechatFlows.Declined.class,()->a.callback(start.attempt(),start.browser(),denied));
      reject(410,()->b.callback(start.attempt(),start.browser(),"ok"));
    }
    var keys = redis.keys(WechatFlows.PREFIX+"*");
    var old = start("website");
    redis.expire(onlyNewKey("flow",keys),java.time.Duration.ZERO);
    reject(410,()->b.callback(old.attempt(),old.browser(),"ok"));
    assertEquals(0,calls.get());
    var failed = start("website");
    assertThrows(WechatOAuthClient.Unavailable.class,()->b.callback(failed.attempt(),failed.browser(),"offline"));
    reject(410,()->a.callback(failed.attempt(),failed.browser(),"ok"));
    reject(410,()->complete(failed));
    assertEquals(1,calls.get());
  }

  @Test void cancellationDuringExchangeOrBeforeCommittingCannotRecreateAFlow() {
    enable();
    var start = start("website");
    var slow = new WechatFlows(redis,json,config,new WechatOAuthClient(json,uri -> {
      b.cancel(start.attempt(),start.browser());
      return "{\"access_token\":\"local\",\"openid\":\"open\"}".getBytes(StandardCharsets.UTF_8);
    }));
    reject(410,()->slow.callback(start.attempt(),start.browser(),"ok"));
    reject(410,()->complete(start));
    var next = authorized("website","ok");
    Grant grant = b.returned(next.attempt(),next.browser());
    a.cancel(next.attempt(),next.browser());
    reject(410,()->b.pending(next.attempt(),next.browser(),grant));
    reject(410,()->b.finish(next.attempt(),next.browser()));
    assertEquals(0,count("user_auth_identities"));
  }

  @Test void revisionAndDisableAreRecheckedBeforeExchangeAndSession() {
    enable();
    var old = start("website");
    enable();
    reject(410,()->b.callback(old.attempt(),old.browser(),"ok"));
    assertEquals(0,calls.get());
    var next = authorized("service","ok");
    jdbc.update("update system_wechat_login_settings set enabled=false,revision=revision+1");
    reject(410,()->complete(next));
    reject(503,()->start("service"));
    assertEquals(0,count("users"));
  }

  @Test void applicationSubjectsStaySeparateAndMatchingUnionSignsInWithoutRewardingAgain() {
    enable();
    UUID user = user();
    Grant website = proof("website","ok"), service = proof("service","ok");
    assertNotEquals(website.open(),service.open());
    assertEquals(website.union(),service.union());
    identity(user,"wechat_open",website.open());
    assertNull(complete(authorized("service","local")));
    assertNull(complete(authorized("service","ok")));
    var first = complete(authorized("website","ok"));
    assertEquals(70,first.creditsRemaining());
    assertEquals(2,count("user_auth_identities"));
    var second = complete(authorized("service","ok"));
    assertEquals(user,second.userId());
    assertEquals(3,count("user_auth_identities"));
    assertEquals(user,auth.require(second.token()).userId());
    assertEquals(user,complete(authorized("service","local")).userId());
    assertEquals(0,count("credit_transactions"));
    assertEquals(0,count("credit_rewards"));
    assertEquals(1,count("users"));
    assertEquals(3,count("user_auth_identities"));
    auth.logout(first.token());
    assertThrows(UserAuthService.UnauthorizedException.class,()->auth.require(first.token()));
    jdbc.update("update users set status='banned' where id=?",user);
    assertThrows(UserAuthService.UnauthorizedException.class,()->auth.require(second.token()));
    for (String status : List.of("banned","disabled")) {
      jdbc.update("update users set status=? where id=?",status,user);
      reject(403,()->complete(authorized("website","ok")));
    }
  }

  private Start beginRegistration(String channel) {
    Start start = authorized(channel,"ok");
    assertNull(complete(start));
    return start;
  }

  private UserAuthService.RegistrationResult register(Start flow, String email, String code, boolean accepted) {
    return register(flow,email,code,accepted,null);
  }

  private UserAuthService.RegistrationResult register(Start flow, String email, String code, boolean accepted, String invite) {
    var request = new WechatAccounts.Registration(flow.attempt(),email,"local-test-password",code,accepted,invite);
    return tx.execute(s -> accounts.register(request,flow.browser()));
  }

  private static final String INVITE="ABCDEFGH2345";
  private UUID inviter() {
    UUID id=user();
    jdbc.update("insert into invitation_codes(user_id,code) values(?,?)",id,INVITE);
    return id;
  }

  @Test void invalidInvitationCanBeChangedOnTheSameAuthorizationBeforeConsumingTheMailProof() {
    enable();
    UUID inviter=inviter();
    String email="invited@example.test";
    var old=redis.keys(WechatFlows.PREFIX+"*");
    var form=beginRegistration("website");
    String key=onlyNewKey("flow",old);
    redis.expire(key,java.time.Duration.ofSeconds(45));
    for(String bad:List.of("bad","XYZZXYZZXYZZ")) reject(400,()->register(form,email,"111111",true,bad));
    assertThrows(UserAuthService.EmailAlreadyExistsException.class,()->register(form,inviter+"@example.test","111111",true,INVITE));
    verifyNoInteractions(verification);
    assertTrue(redis.getExpire(key)>0 && redis.getExpire(key)<=45);
    jdbc.update("update system_reward_settings set invite_points=77,revision=revision+1");
    var signup=register(form,email,"111111",true," abcdefgh2345 ");
    assertEquals(0,signup.creditsRemaining());
    verify(verification).verifyAndConsume(email,"111111");
    reject(410,()->register(form,email,"111111",true,INVITE));
    assertEquals(signup.userId(),complete(authorized("service","ok")).userId());
    assertEquals(2,count("users"));
    assertEquals(1,count("credit_rewards"));
    assertEquals(1,count("credit_grants"));
    assertEquals(1,count("credit_transactions"));
    assertEquals(147,jdbc.queryForObject("select available_points from credit_accounts where user_id=?",Integer.class,inviter));
    assertEquals(1,jdbc.queryForObject("""
        select count(*) from credit_rewards r join credit_grants g on r.grant_id=g.id
          join credit_transactions t on r.transaction_id=t.id
          where r.user_id=? and r.invited_user_id=? and r.settings_revision=2 and r.points=77
          and g.user_id=? and g.source='reward' and g.granted_points=77
          and t.user_id=? and t.type='invite_reward' and t.points=77
        """,Integer.class,inviter,signup.userId(),inviter,inviter));
    assertEquals(0,count("payment_orders"));
  }

  @Test void clearingAnInvalidInvitationSkipsAttributionAndPausedInvitationNeverBackfills() {
    enable();
    UUID inviter=inviter();
    jdbc.update("update system_reward_settings set invite_points=0,revision=revision+1");
    var first=beginRegistration("website");
    reject(400,()->register(first,"clear@example.test","111111",true,"wrong"));
    register(first,"clear@example.test","111111",true,"  ");
    assertEquals(0,count("credit_rewards"));
    var second=authorized("service","local");
    assertNull(complete(second));
    var paused=register(second,"paused@example.test","111111",true,INVITE);
    jdbc.update("update system_reward_settings set invite_points=100,revision=revision+1");
    assertEquals(paused.userId(),complete(authorized("service","local")).userId());
    assertEquals(1,count("credit_rewards"));
    assertEquals(1,jdbc.queryForObject("""
        select count(*) from credit_rewards where invited_user_id=? and user_id=? and points=0
        and transaction_id is null and grant_id is null
        """,Integer.class,paused.userId(),inviter));
    assertEquals(0,count("credit_transactions"));
    assertEquals(0,count("credit_grants"));
  }

  @Test void aFailedLinkCannotLeaveInvitationCreditOrASessionBehind() {
    enable();
    UUID inviter=inviter();
    var before=redis.keys(UserAuthService.SESSION_PREFIX+"*");
    var form=beginRegistration("website");
    jdbc.execute("alter table user_auth_identities add constraint no_write check(provider <> 'wechat_union')");
    assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
        ()->register(form,"failed@example.test","111111",true,INVITE));
    reject(410,()->register(form,"failed@example.test","111111",true,INVITE));
    assertEquals(1,count("users"));
    assertEquals(1,count("credit_accounts"));
    assertEquals(70,jdbc.queryForObject("select available_points from credit_accounts where user_id=?",Integer.class,inviter));
    for (String table:List.of("credit_transactions","credit_grants","credit_rewards","user_auth_identities"))
      assertEquals(0,count(table));
    assertEquals(before,redis.keys(UserAuthService.SESSION_PREFIX+"*"));
  }

  @Test void onlyExplicitRegistrationRecordsAgreementAndReturningWechatSessionsRemainRevocable() {
    enable();
    var signup = register(beginRegistration("website"),"consent@example.test","111111",true);
    String registrationKey = UserAuthService.SESSION_PREFIX + signup.token();
    assertEquals("V1",redis.opsForHash().get(registrationKey,"agreementVersion"));
    for (String channel : List.of("website","service")) {
      var returning = complete(authorized(channel,"ok"));
      assertEquals(signup.userId(),returning.userId());
      String key = UserAuthService.SESSION_PREFIX + returning.token();
      assertFalse(redis.opsForHash().hasKey(key,"agreementVersion"),"No agreement was accepted at sign-in");
      assertTrue(redis.opsForHash().hasKey(key,"authUpdatedAt"));
      assertTrue(redis.getExpire(key)>0);
      assertEquals(signup.userId(),auth.require(returning.token()).userId());
      auth.logout(returning.token());
      assertFalse(redis.hasKey(key));
    }
    assertEquals("V1",redis.opsForHash().get(registrationKey,"agreementVersion"));
    assertEquals(1,count("users"));
    assertEquals(0,count("credit_transactions"));
  }

  @Test void slowReturnReportsOnlyTheRemainingTimeAndDoesNotRestartTheDeadline() {
    enable();
    var old = redis.keys(WechatFlows.PREFIX+"*");
    Start flow = authorized("website","ok");
    String key = onlyNewKey("flow",old);
    assertTrue(redis.expire(key,java.time.Duration.ofSeconds(40)));
    var result = tx.execute(s -> accounts.complete(flow.attempt(),flow.browser()));
    assertTrue(result.bindingRequired());
    assertNull(result.session());
    assertTrue(result.bindingExpiresInMs() > 0 && result.bindingExpiresInMs() <= 40000);
    assertTrue(redis.getExpire(key,TimeUnit.MILLISECONDS) <= result.bindingExpiresInMs());
    reject(410,()->complete(flow));
    assertEquals(0,count("user_auth_identities"));
    assertEquals(0,count("users"));
  }

  @Test void registrationRequiresPendingProofAndVerifiedNewEmailAndPreservesDeadlineOnCorrection() {
    enable();
    String email = "registration@example.test";
    var keys = redis.keys(WechatFlows.PREFIX+"*");
    Start first = authorized("website","ok");
    reject(410,()->register(first,email,"111111",true));
    assertNull(complete(first));
    String pending = onlyNewKey("flow",keys);
    redis.expire(pending,java.time.Duration.ofSeconds(45));
    reject(410,()->register(new Start(first.attempt(),"1".repeat(32),""),email,"111111",true));
    assertThrows(UserAuthService.AgreementRequiredException.class,()->register(first,email,"111111",false));
    assertThrows(UserAuthService.InvalidProfileException.class,()->register(first,"no-email","111111",true));
    var tooLong = new WechatAccounts.Registration(first.attempt(),email,"测".repeat(25),"111111",true,null);
    assertThrows(UserAuthService.InvalidProfileException.class,()->tx.execute(s->accounts.register(tooLong,first.browser())));
    org.mockito.Mockito.verifyNoInteractions(verification);
    org.mockito.Mockito.doThrow(new UserAuthService.VerificationCodeInvalidException())
        .when(verification).verifyAndConsume(email,"123456");
    assertThrows(UserAuthService.VerificationCodeInvalidException.class,()->register(first,email,"123456",true));
    assertTrue(redis.getExpire(pending) > 0 && redis.getExpire(pending) <= 45);
    assertEquals(0,count("users"));
    var result = register(first,"  REGISTRATION@example.test  ","111111",true);
    org.mockito.Mockito.verify(verification).verifyAndConsume(email,"111111");
    assertEquals(email,result.email());
    assertEquals(0,result.creditsRemaining());
    assertFalse(redis.hasKey(pending));
    assertEquals(result.userId(),auth.require(result.token()).userId());
    reject(410,()->register(first,email,"111111",true));
    assertEquals(result.userId(),complete(authorized("service","ok")).userId());
    assertEquals(1,count("users"));
    assertEquals(1,count("credit_accounts"));
    assertEquals(3,count("user_auth_identities"));
    assertEquals(0,count("credit_transactions"));
  }

  @Test void registrationRejectsExistingEmailAndCancelledExpiredOrDisabledAttempts() {
    enable();
    UUID existing = user();
    Start cancelled = beginRegistration("service");
    assertThrows(UserAuthService.EmailAlreadyExistsException.class,()->register(cancelled,existing+"@example.test","111111",true));
    a.cancel(cancelled.attempt(),cancelled.browser());
    reject(410,()->register(cancelled,"new@example.test","111111",true));
    var before = redis.keys(WechatFlows.PREFIX+"*");
    Start expired = beginRegistration("website");
    redis.expire(onlyNewKey("flow",before),java.time.Duration.ZERO);
    reject(410,()->register(expired,"new@example.test","111111",true));
    Start disabled = beginRegistration("website");
    jdbc.update("update system_wechat_login_settings set enabled=false,revision=revision+1");
    reject(410,()->register(disabled,"new@example.test","111111",true));
    org.mockito.Mockito.verifyNoInteractions(verification);
    assertEquals(1,count("users"));
    assertEquals(0,count("user_auth_identities"));
  }

  @Test void oneRegistrationWinsAcrossTwoApplicationsAndConcurrentRequests() throws Exception {
    enable();
    concurrentRegistration(null);
    assertEquals(1,count("users"));
    assertEquals(1,count("credit_accounts"));
    assertEquals(0,count("credit_transactions"));
    assertEquals(0,count("credit_grants"));
    assertEquals(0,count("credit_rewards"));
  }

  @Test void concurrentInvitedRegistrationsRewardTheInviterExactlyOnce() throws Exception {
    enable();
    var inviter=inviter();
    concurrentRegistration(INVITE);
    assertEquals(2,count("users"));
    assertEquals(2,count("credit_accounts"));
    assertEquals(1,count("credit_transactions"));
    assertEquals(1,count("credit_grants"));
    assertEquals(1,count("credit_rewards"));
    assertEquals(120,jdbc.queryForObject("select available_points from credit_accounts where user_id=?",Integer.class,inviter));
  }

  private void concurrentRegistration(String invitationCode) throws Exception {
    List<Start> forms = List.of(beginRegistration("website"),beginRegistration("service"));
    try (var pool = Executors.newFixedThreadPool(6)) {
      var futures = IntStream.range(0,12).mapToObj(i -> pool.submit(() -> {
        try {
          return register(forms.get(i%2),"person"+i+"@example.test","111111",true,invitationCode);
        } catch (ResponseStatusException rejected) {
          assertTrue(List.of(409,410).contains(rejected.getStatusCode().value()));
          return null;
        }
      })).toList();
      int accepted = 0;
      for (var future : futures) {
        var result = future.get(15,TimeUnit.SECONDS);
        if (result != null) {
          assertEquals(result.userId(),auth.require(result.token()).userId());
          accepted++;
        }
      }
      assertEquals(1,accepted);
    }
    assertEquals(2,count("user_auth_identities"));
  }

  @Test void cancelledRegistrationAndDatabaseFailureCannotLeaveAnAccountOrSession() {
    enable();
    var before = redis.keys(UserAuthService.SESSION_PREFIX+"*");
    var cancelled = beginRegistration("website");
    String email = "cancelled@example.test";
    org.mockito.Mockito.doAnswer(call -> {
      a.cancel(cancelled.attempt(),cancelled.browser());
      return null;
    }).when(verification).verifyAndConsume(email,"111111");
    reject(410,()->register(cancelled,email,"111111",true));
    var failed = beginRegistration("service");
    jdbc.execute("alter table user_auth_identities add constraint no_write check(provider <> 'wechat_union')");
    assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
        ()->register(failed,"failed@example.test","111111",true));
    reject(410,()->register(failed,"failed@example.test","111111",true));
    assertEquals(0,count("users"));
    assertEquals(0,count("user_auth_identities"));
    assertEquals(0,count("credit_accounts"));
    assertEquals(before,redis.keys(UserAuthService.SESSION_PREFIX+"*"));
  }

  @Test void conflictsAndMissingBalanceCannotMutateBindingsOrIssueSessions() {
    enable();
    UUID original = user();
    Grant grant = proof("website","ok");
    identity(original,"wechat_open",grant.open());
    jdbc.update("delete from credit_accounts where user_id=?",original);
    var sessions = redis.keys(UserAuthService.SESSION_PREFIX+"*");
    assertThrows(UserAuthService.CreditsUnavailableException.class,()->complete(authorized("website","ok")));
    assertEquals(1,count("user_auth_identities"));
    assertEquals(sessions,redis.keys(UserAuthService.SESSION_PREFIX+"*"));
    identity(original,"wechat_union",grant.union());
    reject(409,()->complete(authorized("website","changed")));
    reject(409,()->complete(authorized("website","other")));
    identity(user(),"wechat_open",proof("service","ok").open());
    reject(409,()->complete(authorized("service","ok")));
    assertEquals(3,count("user_auth_identities"));
    assertEquals(sessions,redis.keys(UserAuthService.SESSION_PREFIX+"*"));
  }
}
