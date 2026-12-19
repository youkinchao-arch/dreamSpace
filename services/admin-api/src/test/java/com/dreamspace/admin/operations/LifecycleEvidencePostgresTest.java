package com.dreamspace.admin.operations;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@EnabledIfEnvironmentVariable(named="DS_POSTGRES_TEST",matches="true")
class LifecycleEvidencePostgresTest {
  @Test void triggerCapturesOnlyTaskStatusTransitions() throws Exception {
    String url=System.getenv().getOrDefault("DS_TEST_DATABASE_URL","jdbc:postgresql://127.0.0.1:5432/dreamspace_dev");
    String user=System.getenv().getOrDefault("DS_TEST_DATABASE_USER","wing");
    String password=System.getenv().getOrDefault("DS_TEST_DATABASE_PASSWORD","");
    var root=new JdbcTemplate(new DriverManagerDataSource(url,user,password));
    String schema="ds_lifecycle_test_"+UUID.randomUUID().toString().replace("-",""); root.execute("create schema "+schema);
    try {
      var jdbc=new JdbcTemplate(new DriverManagerDataSource(url+"?currentSchema="+schema,user,password));
      jdbc.execute("create table generation_tasks(id uuid primary key,status varchar(32),updated_at timestamptz)");
      Path project=Path.of("").toAbsolutePath(); while(!Files.isDirectory(project.resolve("database/migrations")))project=project.getParent();
      jdbc.execute(Files.readString(project.resolve("database/migrations/V34__generation_task_lifecycle_events.sql")));
      UUID task=UUID.randomUUID(); jdbc.update("insert into generation_tasks(id,status) values (?,?)",task,"queued");
      jdbc.update("update generation_tasks set updated_at=now() where id=?",task);
      jdbc.update("update generation_tasks set status=? where id=?","running",task);
      jdbc.update("update generation_tasks set status=? where id=?","failed",task);
      List<Map<String,Object>> rows=jdbc.queryForList("select from_status,to_status from generation_task_lifecycle_events where task_id=? order by occurred_at,id",task);
      assertEquals(List.of("queued", "running", "failed"),rows.stream().map(row->row.get("to_status")).toList());
      assertNull(rows.getFirst().get("from_status"));
      assertEquals("queued",rows.get(1).get("from_status"));
      assertEquals(3,rows.size());
    } finally { root.execute("drop schema "+schema+" cascade"); }
  }
}
