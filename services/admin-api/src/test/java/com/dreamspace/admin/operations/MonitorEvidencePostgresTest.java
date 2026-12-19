package com.dreamspace.admin.operations;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import com.dreamspace.shared.operations.ServiceInstanceMetricsCollector;

/** Real SQL and optional migration verification, confined to a disposable schema. */
@EnabledIfEnvironmentVariable(named="DS_POSTGRES_TEST",matches="true")
class MonitorEvidencePostgresTest {
  static JdbcTemplate root, jdbc;
  static String schema;
  static OffsetDateTime now;

  @BeforeAll static void setup() throws Exception {
    String url=System.getenv().getOrDefault("DS_TEST_DATABASE_URL","jdbc:postgresql://127.0.0.1:5432/dreamspace_dev");
    String user=System.getenv().getOrDefault("DS_TEST_DATABASE_USER","wing");
    String password=System.getenv().getOrDefault("DS_TEST_DATABASE_PASSWORD","");
    root=new JdbcTemplate(new DriverManagerDataSource(url,user,password));
    schema="ds_monitor_test_"+UUID.randomUUID().toString().replace("-","");
    root.execute("create schema "+schema);
    jdbc=new JdbcTemplate(new DriverManagerDataSource(url+(url.contains("?")?"&":"?")+"currentSchema="+schema+"&options=-c%20TimeZone%3DUTC",user,password));
    Path project=Path.of("").toAbsolutePath();
    while(!Files.isDirectory(project.resolve("database/migrations"))) project=project.getParent();
    jdbc.execute(Files.readString(project.resolve("database/migrations/V32__operations_instance_metric_samples.sql")));
    jdbc.execute("create table task_attempts(id uuid default gen_random_uuid(),created_at timestamptz,node_role text,error_type text,response_status integer,duration_ms integer)");
    jdbc.execute("create table generation_tasks(created_at timestamptz)");
    jdbc.execute("create table outbox_events(occurred_at timestamptz)");
    jdbc.execute("create table inbox_events(received_at timestamptz)");
    now=OffsetDateTime.now().minusMinutes(2);
    jdbc.update("insert into generation_tasks values (?),(?)",now,now);
    jdbc.update("insert into outbox_events values (?)",now);
    jdbc.update("insert into inbox_events values (?)",now);
    jdbc.update("insert into task_attempts(created_at,node_role,response_status,error_type,duration_ms) values (?,'primary',200,null,1000),(?,'primary',503,'unavailable',3000),(?,'backup',200,null,2000),(?,'primary',null,null,0)",now,now,now,now);
  }

  @AfterAll static void cleanup(){
    if(root!=null&&schema!=null&&schema.matches("ds_monitor_test_[0-9a-f]{32}"))root.execute("drop schema "+schema+" cascade");
  }

  @Test void histogramUsesRawCompletedSamplesAndContainsEmptyTimeBuckets(){
    Map<String,Object> result=new OperationsAdminController(jdbc).monitorTrends(6,"hour");
    Map<?,?> summary=(Map<?,?>)result.get("summary");
    assertEquals(4L,summary.get("requests"));
    assertEquals(2L,summary.get("successes"));
    assertEquals(3L,summary.get("completed"));
    assertEquals(1L,summary.get("errors"));
    assertEquals(2900d,((Number)summary.get("p95_ms")).doubleValue(),.01);
    assertEquals(2000d,((Number)summary.get("p50_ms")).doubleValue(),.01);
    assertEquals(2L,summary.get("generationTasks"));
    assertEquals(1L,summary.get("outboxMessages"));
    List<?> points=(List<?>)result.get("points");
    assertEquals(7,points.size());
    assertEquals(4L,points.stream().mapToLong(row->((Number)((Map<?,?>)row).get("requests")).longValue()).sum());
    assertEquals(2L,points.stream().mapToLong(row->((Number)((Map<?,?>)row).get("successes")).longValue()).sum());
    assertEquals(3L,points.stream().mapToLong(row->((Number)((Map<?,?>)row).get("completed")).longValue()).sum());
    assertEquals(2L,points.stream().mapToLong(row->((Number)((Map<?,?>)row).get("generation_tasks")).longValue()).sum());
    assertEquals(1L,points.stream().mapToLong(row->((Number)((Map<?,?>)row).get("outbox_messages")).longValue()).sum());
    assertEquals(1L,points.stream().mapToLong(row->((Number)((Map<?,?>)row).get("inbox_messages")).longValue()).sum());
    assertTrue(points.stream().map(row->(Map<?,?>)row).anyMatch(row->((Number)row.get("requests")).longValue()==0&&row.get("p95_ms")==null));
    List<?> days=(List<?>)new OperationsAdminController(jdbc).monitorTrends(48,"day").get("points");
    assertEquals(3,days.size());
    assertTrue(days.stream().allMatch(row->((java.sql.Timestamp)((Map<?,?>)row).get("bucket")).toInstant().atZone(java.time.ZoneId.of("Asia/Shanghai")).getHour()==0));
  }

  @Test void minuteWindowHasExactBoundsAndNeverMultipliesIndependentMessageFacts(){
    var controller=new OperationsAdminController(jdbc);
    Map<String,Object> result=controller.monitorTrends(1,"minute",5);
    assertEquals(5,result.get("windowMinutes"));
    assertEquals("Asia/Shanghai",result.get("timezone"));
    assertEquals(300,java.time.Duration.between((OffsetDateTime)result.get("from"),(OffsetDateTime)result.get("to")).getSeconds());
    List<?> points=(List<?>)result.get("points");
    assertEquals(6,points.size());
    assertEquals(4L,points.stream().mapToLong(row->((Number)((Map<?,?>)row).get("requests")).longValue()).sum());
    assertEquals(1L,points.stream().mapToLong(row->((Number)((Map<?,?>)row).get("outbox_messages")).longValue()).sum());
    assertEquals(5,controller.monitorErrors(1,5).get("windowMinutes"));
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->controller.monitorTrends(1,"minute",61));
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->controller.monitorTrends(1,"minute",4));
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->controller.monitorErrors(1,10081));
  }

  @Test void successfulAndUnfinishedAttemptsNeverAppearAsUnknownErrors(){
    Map<String,Object> result=new OperationsAdminController(jdbc).monitorErrors(6);
    List<?> errors=(List<?>)result.get("byErrorType");
    assertEquals(1,errors.size());
    assertEquals("unavailable",((Map<?,?>)errors.getFirst()).get("error_type"));
    assertEquals(1L,((Map<?,?>)errors.getFirst()).get("errors"));
  }

  @Test void servicesPersistIndependentSamplesAndExpiredInstancesRemainVisible(){
    var user=new ServiceInstanceMetricsCollector("user-api");
    var worker=new ServiceInstanceMetricsCollector("generation-worker");
    user.setJdbcTemplate(jdbc);worker.setJdbcTemplate(jdbc);
    user.sample();worker.sample();
    String userId=(String)user.snapshot().get("instanceId");
    assertEquals("available",user.snapshot().get("persistence"));
    assertNotNull(((Map<?,?>)user.snapshot().get("instance")).get("nonHeapUsedBytes"));
    assertNotEquals(userId,worker.snapshot().get("instanceId"));
    jdbc.update("insert into operations_instance_metric_samples(instance_id,observed_at) values('admin-api-old',?),('admin-api-old',?)",now.minusMinutes(10),now.minusMinutes(6));
    Map<String,Object> result=new OperationsAdminController(jdbc).monitorInstances();
    List<?> instances=(List<?>)result.get("instances");
    assertEquals(3,instances.size());
    Map<?,?> stale=instances.stream().map(row->(Map<?,?>)row).filter(row->row.get("instance_id").equals("admin-api-old")).findFirst().orElseThrow();
    assertEquals("stale",stale.get("status"));
    assertTrue(((Number)stale.get("age_seconds")).longValue()>180);
    assertTrue(instances.stream().map(row->(Map<?,?>)row).anyMatch(row->row.get("instance_id").equals(userId)&&row.get("status").equals("current")));
    long before=jdbc.queryForObject("select count(*) from operations_instance_metric_samples",Long.class);
    new OperationsAdminController(jdbc).monitorInstances();
    user.snapshot();
    assertEquals(before,jdbc.queryForObject("select count(*) from operations_instance_metric_samples",Long.class));
  }
}
