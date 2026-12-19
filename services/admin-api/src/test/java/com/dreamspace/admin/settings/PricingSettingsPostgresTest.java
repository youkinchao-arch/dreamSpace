package com.dreamspace.admin.settings;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@EnabledIfEnvironmentVariable(named="DS_POSTGRES_TEST",matches="true")
class PricingSettingsPostgresTest {
  JdbcTemplate root,jdbc; String schema; TransactionTemplate tx; PricingSettingsService service;
  @BeforeEach void setup() throws Exception {
    String url=System.getenv().getOrDefault("DS_TEST_DATABASE_URL","jdbc:postgresql://127.0.0.1:5432/dreamspace_dev");
    String user=System.getenv().getOrDefault("DS_TEST_DATABASE_USER","wing"),password=System.getenv().getOrDefault("DS_TEST_DATABASE_PASSWORD","");
    root=new JdbcTemplate(new DriverManagerDataSource(url,user,password));
    schema="ds_pricing_admin_test_"+UUID.randomUUID().toString().replace("-",""); root.execute("create schema "+schema);
    var ds=new DriverManagerDataSource(url+"?currentSchema="+schema,user,password);
    jdbc=new JdbcTemplate(ds);tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
    Path path=Path.of("").toAbsolutePath();while(!Files.isDirectory(path.resolve("database/migrations")))path=path.getParent();
    try(var files=Files.list(path.resolve("database/migrations"))) {
      for(Path file:files.filter(p->p.toString().endsWith(".sql")).sorted(Comparator.comparingInt(p->Integer.parseInt(p.getFileName().toString().split("__")[0].substring(1)))).toList())
        jdbc.execute(Files.readString(file).replace("CREATE EXTENSION IF NOT EXISTS pgcrypto;",""));
    }
    service=new PricingSettingsService(jdbc,new ObjectMapper().findAndRegisterModules());
  }
  @AfterEach void cleanup() { if(schema!=null&&schema.matches("ds_pricing_admin_test_[0-9a-f]{32}"))root.execute("drop schema "+schema+" cascade"); }
  PricingSettingsService.Input image(long version,int rate) { return new PricingSettingsService.Input(version,rate,rate*2,null,null,null,null,null,null); }
  @Test void savesAreAtomicIdempotentAuditedAndRejectConflictingStaleEdits() {
    var saved=tx.execute(s->service.save("image",image(0,12),"staff-12"));
    assertEquals(1,saved.version()); assertEquals(12,saved.effectivePoints().get("2K"));
    assertEquals(1,tx.execute(s->service.save("image",image(0,12),"staff-12")).version());
    assertEquals(1,jdbc.queryForObject("select count(*) from pricing_configuration_audits",Integer.class));
    assertEquals("staff-12",jdbc.queryForObject("select changed_by from pricing_configuration_audits",String.class));
    assertTrue(jdbc.queryForObject("select before_state->>'standard2k' from pricing_configuration_audits",String.class).equals("10"));
    assertEquals(409,assertThrows(ResponseStatusException.class,()->tx.execute(s->service.save("image",image(0,13),"stale"))).getStatusCode().value());
    assertEquals(12,service.get("image").standard2k());
  }
  @Test void videoHasNoFabricatedDefaultAndSavesPerSecondWithoutEnablingTaskBilling() {
    var initial=service.get("video"); assertEquals("unconfigured",initial.status()); assertTrue(initial.effectivePoints().isEmpty());
    var saved=tx.execute(s->service.save("video",new PricingSettingsService.Input(0L,null,null,null,null,8,null,null,null),"video-staff"));
    assertEquals("second",saved.unit());assertEquals(8,saved.effectivePoints().get("second"));assertFalse(saved.billingAvailable());
    assertEquals(10,service.get("image").standard2k());
  }
  @Test void incompletePromotionsOutOfRangeAndWrongTypeFieldsNeverWrite() {
    var inputs=List.of(image(0,0),image(0,1000001),new PricingSettingsService.Input(0L,10,20,5,null,null,null,null,null),
        new PricingSettingsService.Input(0L,10,20,null,null,5,null,null,null));
    for(var input:inputs)assertEquals(400,assertThrows(ResponseStatusException.class,()->tx.execute(s->service.save("image",input,"test"))).getStatusCode().value());
    assertThrows(ResponseStatusException.class,()->service.get("invalid"));
    assertEquals(0,jdbc.queryForObject("select count(*) from pricing_configuration_audits",Integer.class));
    assertEquals(10,service.get("image").standard2k());
  }
  @Test void auditFailureRollsBackThePriceChange() {
    jdbc.execute("alter table pricing_configuration_audits add constraint reject_test_actor check(changed_by<>'rollback-test')");
    assertThrows(Exception.class,()->tx.execute(s->service.save("image",image(0,12),"rollback-test")));
    assertEquals(10,service.get("image").standard2k());assertEquals(0,service.get("image").version());
  }
}
