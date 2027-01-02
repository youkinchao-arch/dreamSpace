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
    b = spy(node());
    auth = new UserAuthService("unused","unused-password",UUID.randomUUID(),600,redis,jdbc,new RewardService(jdbc));
    verification = org.mockito.Mockito.mock(EmailVerificationService.class);
    accounts = new WechatAccounts(config,b,auth,new IdentityAccounts(jdbc,auth));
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
  private UserAuthService.RegistrationResult bind(Start flow, UUID user, String password) {
    return tx.execute(s -> accounts.bind(flow.attempt(),flow.browser(),user+"@example.test",password));
  }

  // Keep the actual mail throttling, account-scoped proof and Redis consumption. Only SMTP is replaced.
  private java.util.concurrent.atomic.AtomicReference<String> captureMail() {
    var sent = new java.util.concurrent.atomic.AtomicReference<String>();
    verification = spy(new EmailVerificationService(jdbc,redis,KEY,"","Test"));
    doAnswer(call -> { sent.set(call.getArgument(1)); return null; })
        .when(verification).sendMail(anyString(),anyString(),anyBoolean());
    return sent;
  }

  @Test void existingAccountProvesPasswordWithoutMailOrNewAccountOrReward() {
    enable();
    var user = existing();
    String email = user+"@example.test";
    var before = redis.keys(UserAuthService.SESSION_PREFIX+"*");
    var keys = redis.keys(WechatFlows.PREFIX+"*");
    var flow = beginRegistration("website");
    String key = onlyNewKey("flow",keys);
    redis.expire(key,java.time.Duration.ofSeconds(45));
    reject(400,()->bind(flow,user,"wrong"));
    reject(400,()->bind(flow,user,"测".repeat(25)));
    reject(400,()->bind(flow,UUID.randomUUID(),PASSWORD));
    reject(410,()->bind(new Start(flow.attempt(),"0".repeat(32),""),user,PASSWORD));
    assertEquals(before,redis.keys(UserAuthService.SESSION_PREFIX+"*"));
    assertEquals(0,count("user_auth_identities"));
    var other = beginRegistration("service");
    assertTrue(redis.getExpire(key)>0 && redis.getExpire(key)<=45);
    var result = tx.execute(s -> accounts.bind(flow.attempt(),flow.browser()," "+email.toUpperCase()+" ",PASSWORD));
    assertEquals(user,auth.require(result.token()).userId());
    assertEquals(70,result.creditsRemaining());
    assertFalse(redis.opsForHash().hasKey(UserAuthService.SESSION_PREFIX+result.token(),"agreementVersion"));
    assertFalse(redis.hasKey(key));
    reject(410,()->bind(flow,user,PASSWORD));
    reject(409,()->bind(other,user,PASSWORD));
    assertEquals(user,auth.login(email,PASSWORD).userId());
    assertEquals(user,complete(authorized("service","ok")).userId());
    assertEquals(1,count("users"));
    assertEquals(1,count("credit_accounts"));
    assertEquals(0,count("credit_rewards"));
    assertEquals(0,count("credit_transactions"));
    assertEquals(2,count("user_identity_audits where action='link' and method='wechat'"));
    verifyNoInteractions(verification);
  }

  @Test void bindingChecksCurrentStatusPasswordAndConfiguration() {
    enable();
    UUID user = existing();
    var form = beginRegistration("service");
    for (String status : List.of("banned","disabled")) {
      jdbc.update("update users set status=? where id=?",status,user);
      reject(400,()->bind(form,user,PASSWORD));
    }
    jdbc.update("update users set status='active',password_hash=? where id=?",
        new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(4).encode("new-password"),user);
    reject(400,()->bind(form,user,PASSWORD));
    jdbc.update("update system_wechat_login_settings set revision=revision+1");
    reject(410,()->bind(form,user,"new-password"));
    assertEquals(0,count("user_auth_identities"));
    assertEquals(0,count("user_identity_audits"));
  }

  private UserAuthService.RegistrationResult linkEmail(String token, String email, String code) {
    return tx.execute(s -> auth.linkEmail(token,email,PASSWORD,code,verification));
  }

  @Test void emailIsOptionalAndOnlyTheDedicatedAccountBoundProofCanAddIt() {
    enable();
    var account = register(beginRegistration("website"),true);
    var other = complete(authorized("service","ok"));
    String email = UUID.randomUUID()+"@example.test";
    assertNull(auth.profile(account.token()).email());
    assertThrows(UserAuthService.InvalidProfileException.class,
        ()->tx.execute(s->auth.updateProfile(account.token(),email,PASSWORD,null)));
    assertThrows(UserAuthService.CurrentPasswordInvalidException.class,
        ()->auth.updatePassword(account.token(),PASSWORD,"another-password"));
    var sent = captureMail();
    auth.sendEmailLinkCode(account.token(),email,schema,verification);
    String code = sent.get();
    assertTrue(code.matches("[0-9]{6}"));
    verify(verification).sendMail(email,code,true);
    assertThrows(UserAuthService.VerificationRateLimitException.class,
        ()->auth.sendEmailLinkCode(account.token(),email,schema,verification));
    assertThrows(UserAuthService.VerificationCodeInvalidException.class,()->verification.verifyAndConsume(email,code));
    assertThrows(UserAuthService.VerificationCodeInvalidException.class,
        ()->verification.consumeBinding(email,code,UUID.randomUUID()));
    assertThrows(UserAuthService.VerificationCodeInvalidException.class,
        ()->linkEmail(account.token(),email,"111111".equals(code) ? "222222" : "111111"));
    assertThrows(UserAuthService.InvalidProfileException.class,
        ()->tx.execute(s->auth.linkEmail(account.token(),email,"测".repeat(25),code,verification)));
    var linked = linkEmail(account.token()," "+email.toUpperCase()+" ",code);
    assertEquals(email,linked.email());
    assertEquals(account.userId(),linked.userId());
    assertThrows(UserAuthService.VerificationCodeInvalidException.class,()->verification.consumeBinding(email,code,linked.userId()));
    assertThrows(UserAuthService.UnauthorizedException.class,()->auth.require(account.token()));
    assertThrows(UserAuthService.UnauthorizedException.class,()->auth.require(other.token()));
    assertEquals(email,auth.profile(linked.token()).email());
    assertEquals(account.userId(),auth.login(email,PASSWORD).userId());
    assertEquals(email,complete(authorized("website","ok")).email());
    assertThrows(UserAuthService.InvalidProfileException.class,()->linkEmail(linked.token(),email,code));
    assertEquals(1,count("users"));
    assertEquals(1,count("credit_accounts"));
    assertEquals(1,count("user_identity_audits where method='email' and action='link'"));
    assertEquals(0,count("credit_rewards"));
  }

  @Test void emailLinkRejectsRegistrationCodesExpiredCodesAndExistingAccountsAndRecoversFromMailFailure() {
    enable();
    var account = register(beginRegistration("website"),true);
    var mail = captureMail();
    String token = account.token(), occupied = existing()+"@example.test";
    assertThrows(UserAuthService.EmailAlreadyExistsException.class,
        ()->auth.sendEmailLinkCode(token,occupied,schema,verification));
    assertThrows(UserAuthService.EmailAlreadyExistsException.class,()->linkEmail(token,occupied,"123456"));
    assertNull(mail.get());
    String fresh = UUID.randomUUID()+"@example.test";
    verification.send(fresh,schema);
    String signupCode = mail.get();
    assertThrows(UserAuthService.VerificationCodeInvalidException.class,()->linkEmail(token,fresh,signupCode));
    verification.verifyAndConsume(fresh,signupCode);
    var keys = redis.keys("dreamspace:user:email-verification:link:*");
    String address = UUID.randomUUID()+"@example.test";
    doThrow(new UserAuthService.MailUnavailableException()).doAnswer(call->{mail.set(call.getArgument(1));return null;})
        .when(verification).sendMail(eq(address),anyString(),eq(true));
    assertThrows(UserAuthService.MailUnavailableException.class,
        ()->auth.sendEmailLinkCode(token,address,schema,verification));
    auth.sendEmailLinkCode(token,address,schema,verification);
    var added = redis.keys("dreamspace:user:email-verification:link:*");
    added.removeAll(keys);
    assertEquals(1,added.size());
    redis.expire(added.iterator().next(),java.time.Duration.ZERO);
    assertThrows(UserAuthService.VerificationCodeInvalidException.class,()->linkEmail(token,address,mail.get()));
    assertNull(auth.profile(token).email());
    assertEquals(0,count("user_identity_audits where method='email'"));
  }

  @Test void futurePhoneVerifierCanRegisterAnIndependentAccountOnlyAfterSignInProofAndConsent() {
    VerifiedIdentity.Verifier<String> verifier = VerifiedIdentity::phone;
    var accounts = new IdentityAccounts(jdbc,auth);
    var signIn = verifier.verify("opaque-test-subject",VerifiedIdentity.Purpose.SIGN_IN);
    var link = verifier.verify("opaque-test-subject",VerifiedIdentity.Purpose.LINK);
    assertThrows(IllegalArgumentException.class,()->verifier.verify("",VerifiedIdentity.Purpose.SIGN_IN));
    assertThrows(IllegalArgumentException.class,()->verifier.verify("x".repeat(256),VerifiedIdentity.Purpose.LINK));
    assertThrows(UnsupportedOperationException.class,()->signIn.subjects().clear());
    assertThrows(IdentityAccounts.Conflict.class,()->tx.execute(s->accounts.register(link,true,null)));
    assertThrows(UserAuthService.AgreementRequiredException.class,()->tx.execute(s->accounts.register(signIn,false,null)));
    assertEquals(0,count("users"));
    var created = tx.execute(s->accounts.register(signIn,true,null));
    assertNull(created.email());
    assertEquals(created.userId(),auth.require(created.token()).userId());
    assertEquals(created.userId(),tx.execute(s->accounts.signIn(signIn)).orElseThrow().userId());
    assertThrows(IdentityAccounts.Conflict.class,()->tx.execute(s->accounts.register(signIn,true,null)));
    assertEquals(1,count("users where email is null and password_hash is null"));
    assertEquals(1,count("credit_accounts"));
    assertEquals(1,count("user_identity_audits where action='register' and method='phone'"));
    assertEquals(0,count("credit_rewards"));
    verifyNoInteractions(verification);
  }

  @Test void futureVerifiedPhoneCanShareAnAccountWithoutSharingAProofOrIssuingNewRewards() {
    enable();
    var signup = register(beginRegistration("website"),true);
    VerifiedIdentity.Verifier<String> verified = (opaque, purpose) -> VerifiedIdentity.phone(opaque,purpose);
    var link = verified.verify("test-opaque-subject",VerifiedIdentity.Purpose.LINK);
    var login = verified.verify("test-opaque-subject",VerifiedIdentity.Purpose.SIGN_IN);
    var accounts = new IdentityAccounts(jdbc,auth);
    assertFalse(login.toString().contains("test-opaque-subject"));
    assertTrue(tx.execute(s->accounts.signIn(login)).isEmpty());
    assertThrows(IdentityAccounts.Conflict.class,()->tx.execute(s->accounts.signIn(link)));
    assertThrows(IdentityAccounts.Conflict.class,()->tx.execute(s->accounts.link(signup.userId(),login)));
    var linked = tx.execute(s -> accounts.link(signup.userId(),link));
    assertEquals(signup.userId(),auth.require(linked.token()).userId());
    var returning = tx.execute(s -> accounts.signIn(login)).orElseThrow();
    assertEquals(signup.userId(),auth.require(returning.token()).userId());
    assertEquals(signup.userId(),complete(authorized("website","ok")).userId());
    UUID other = existing();
    assertThrows(IdentityAccounts.Conflict.class,()->tx.execute(s->accounts.link(other,link)));
    assertThrows(IdentityAccounts.Conflict.class,()->tx.execute(s->accounts.register(login,true,null)));
    var different = verified.verify("another-subject",VerifiedIdentity.Purpose.LINK);
    assertThrows(IdentityAccounts.Conflict.class,()->tx.execute(s->accounts.link(signup.userId(),different)));
    assertEquals(1,count("user_auth_identities where provider='phone'"));
    assertEquals(1,count("user_identity_audits where method='phone'"));
    assertEquals(0,count("credit_rewards"));
    for (String state: List.of("banned","disabled")) {
      jdbc.update("update users set status=? where id=?",state,signup.userId());
      assertThrows(IdentityAccounts.Inactive.class,()->tx.execute(s->accounts.signIn(login)));
      assertThrows(UserAuthService.UnauthorizedException.class,()->auth.require(returning.token()));
    }
  }

  @Test void emailLessInviterCanReferBothVerifiedExternalAndEmailAccounts() {
    enable();
    var signup = register(beginRegistration("website"),true);
    var reward = new RewardService(jdbc);
    var code = tx.execute(s -> reward.invitation(signup.userId())).code();
    var second = authorized("service","local");
    assertNull(complete(second));
    var referred = register(second,true,code);
    assertNotEquals(signup.userId(),referred.userId());
    var email = UUID.randomUUID()+"@example.test";
    var sent = captureMail();
    verification.send(email,schema);
    tx.execute(s -> auth.register(email,PASSWORD,sent.get(),true,verification,code));
    assertEquals(2,count("credit_rewards where invited_user_id is not null"));
    assertEquals(100,auth.require(signup.token()).creditsRemaining());
    assertEquals(0,auth.require(referred.token()).creditsRemaining());
  }

  @Test void emailLinkRacesAndRollbackCannotLoseTheOriginalIdentityOrReuseTheCode() throws Exception {
    enable();
    var account = register(beginRegistration("website"),true);
    var mail = captureMail();
    var email = UUID.randomUUID()+"@example.test";
    auth.sendEmailLinkCode(account.token(),email,schema,verification);
    String firstCode = mail.get();
    var before = redis.keys(UserAuthService.SESSION_PREFIX+"*");
    tx.executeWithoutResult(s->{
      linkEmail(account.token(),email,firstCode);
      s.setRollbackOnly();
    });
    assertEquals(before,redis.keys(UserAuthService.SESSION_PREFIX+"*"));
    assertNull(auth.profile(account.token()).email());
    assertThrows(UserAuthService.VerificationCodeInvalidException.class,()->linkEmail(account.token(),email,firstCode));
    var address = UUID.randomUUID()+"@example.test";
    auth.sendEmailLinkCode(account.token(),address,schema,verification);
    var code = mail.get();
    try (var pool=Executors.newFixedThreadPool(4)) {
      var futures=IntStream.range(0,8).mapToObj(i->pool.submit(()->{
        try { return linkEmail(account.token(),address,code); }
        catch (UserAuthService.UnauthorizedException | UserAuthService.InvalidProfileException expected) { return null; }
      })).toList();
      int accepted=0;
      for (var future:futures) {
        var result=future.get(15,TimeUnit.SECONDS);
        if (result==null) continue;
        accepted++;
        assertEquals(account.userId(),auth.require(result.token()).userId());
      }
      assertEquals(1,accepted);
    }
    assertEquals(1,count("user_identity_audits where method='email'"));
    assertEquals(1,count("users"));
  }

  @Test void concurrentBindsUseOneProofAndCannotReplaceAnotherProviderIdentity() throws Exception {
    enable();
    UUID user = existing();
    var flow = beginRegistration("website");
    try (var pool=Executors.newFixedThreadPool(6)) {
      var futures=IntStream.range(0,12).mapToObj(i->pool.submit(()->{
        try { assertEquals(user,bind(flow,user,PASSWORD).userId()); return 1; }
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
    UUID user = existing();
    Grant original = proof("website","other");
    identity(user,"wechat_open",original.open());
    var sessions = redis.keys(UserAuthService.SESSION_PREFIX+"*");
    var flow = beginRegistration("website");
    reject(409,()->bind(flow,user,PASSWORD));
    reject(410,()->bind(flow,user,PASSWORD));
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
    cancelAtCommit(cancelled);
    reject(410,()->bind(cancelled,user,PASSWORD));
    var failed = beginRegistration("service");
    jdbc.execute("alter table user_auth_identities add constraint no_write check(provider <> 'wechat_union')");
    assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
        ()->bind(failed,user,PASSWORD));
    reject(410,()->bind(failed,user,PASSWORD));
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

  private void cancelAtCommit(Start flow) {
    doAnswer(call -> {
      a.cancel(flow.attempt(),flow.browser());
      return call.callRealMethod();
    }).when(b).finish(flow.attempt(),flow.browser());
  }

  private UserAuthService.RegistrationResult register(Start flow, boolean accepted) {
    return register(flow,accepted,null);
  }

  private UserAuthService.RegistrationResult register(Start flow, boolean accepted, String invite) {
    var request = new WechatAccounts.Registration(flow.attempt(),accepted,invite);
    return tx.execute(s -> accounts.register(request,flow.browser()));
  }

  private static final String INVITE="ABCDEFGH2345";
  private UUID inviter() {
    UUID id=user();
    jdbc.update("insert into invitation_codes(user_id,code) values(?,?)",id,INVITE);
    return id;
  }

  @Test void invalidInvitationCanBeChangedOnTheSameAuthorizationWithoutMail() {
    enable();
    UUID inviter=inviter();
    var old=redis.keys(WechatFlows.PREFIX+"*");
    var form=beginRegistration("website");
    String key=onlyNewKey("flow",old);
    redis.expire(key,java.time.Duration.ofSeconds(45));
    for(String bad:List.of("bad","XYZZXYZZXYZZ")) reject(400,()->register(form,true,bad));
    verifyNoInteractions(verification);
    assertTrue(redis.getExpire(key)>0 && redis.getExpire(key)<=45);
    jdbc.update("update system_reward_settings set invite_points=77,revision=revision+1");
    var signup=register(form,true," abcdefgh2345 ");
    assertEquals(0,signup.creditsRemaining());
    verifyNoInteractions(verification);
    reject(410,()->register(form,true,INVITE));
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
    reject(400,()->register(first,true,"wrong"));
    register(first,true,"  ");
    assertEquals(0,count("credit_rewards"));
    var second=authorized("service","local");
    assertNull(complete(second));
    var paused=register(second,true,INVITE);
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
        ()->register(form,true,INVITE));
    reject(410,()->register(form,true,INVITE));
    assertEquals(1,count("users"));
    assertEquals(1,count("credit_accounts"));
    assertEquals(70,jdbc.queryForObject("select available_points from credit_accounts where user_id=?",Integer.class,inviter));
    for (String table:List.of("credit_transactions","credit_grants","credit_rewards","user_auth_identities"))
      assertEquals(0,count(table));
    assertEquals(before,redis.keys(UserAuthService.SESSION_PREFIX+"*"));
    assertEquals(0,count("agreement_acceptances"));
  }

  @Test void onlyExplicitRegistrationRecordsAgreementAndReturningWechatSessionsRemainRevocable() {
    enable();
    var signup = register(beginRegistration("website"),true);
    assertEquals(RegistrationConsent.DOCUMENTS.stream().sorted().toList(),jdbc.queryForList(
        "select agreement_version from agreement_acceptances where user_id=? and ip is null order by agreement_version",
        String.class,signup.userId()));
    String registrationKey = UserAuthService.SESSION_PREFIX + signup.token();
    assertEquals(RegistrationConsent.EDITION,redis.opsForHash().get(registrationKey,"agreementVersion"));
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
    assertEquals(RegistrationConsent.EDITION,redis.opsForHash().get(registrationKey,"agreementVersion"));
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

  @Test void registrationRequiresPendingProofAndConsentAndPreservesDeadlineOnCorrection() {
    enable();
    var keys = redis.keys(WechatFlows.PREFIX+"*");
    Start first = authorized("website","ok");
    reject(410,()->register(first,true));
    assertNull(complete(first));
    String pending = onlyNewKey("flow",keys);
    redis.expire(pending,java.time.Duration.ofSeconds(45));
    reject(410,()->register(new Start(first.attempt(),"1".repeat(32),""),true));
    assertThrows(UserAuthService.AgreementRequiredException.class,()->register(first,false));
    assertTrue(redis.getExpire(pending) > 0 && redis.getExpire(pending) <= 45);
    assertEquals(0,count("users"));
    var result = register(first,true);
    verifyNoInteractions(verification);
    assertNull(result.email());
    assertEquals(1,count("users where email is null and password_hash is null"));
    assertEquals(1,count("user_identity_audits where method='wechat' and action='register'"));
    assertEquals(0,result.creditsRemaining());
    assertFalse(redis.hasKey(pending));
    assertEquals(result.userId(),auth.require(result.token()).userId());
    reject(410,()->register(first,true));
    assertEquals(result.userId(),complete(authorized("service","ok")).userId());
    assertEquals(1,count("users"));
    assertEquals(1,count("credit_accounts"));
    assertEquals(3,count("user_auth_identities"));
    assertEquals(0,count("credit_transactions"));
  }

  @Test void registrationRejectsCancelledExpiredOrDisabledAttempts() {
    enable();
    UUID existing = user();
    Start cancelled = beginRegistration("service");
    a.cancel(cancelled.attempt(),cancelled.browser());
    reject(410,()->register(cancelled,true));
    var before = redis.keys(WechatFlows.PREFIX+"*");
    Start expired = beginRegistration("website");
    redis.expire(onlyNewKey("flow",before),java.time.Duration.ZERO);
    reject(410,()->register(expired,true));
    Start disabled = beginRegistration("website");
    jdbc.update("update system_wechat_login_settings set enabled=false,revision=revision+1");
    reject(410,()->register(disabled,true));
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
          return register(forms.get(i%2),true,invitationCode);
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
    cancelAtCommit(cancelled);
    reject(410,()->register(cancelled,true));
    var failed = beginRegistration("service");
    jdbc.execute("alter table user_auth_identities add constraint no_write check(provider <> 'wechat_union')");
    assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
        ()->register(failed,true));
    reject(410,()->register(failed,true));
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
