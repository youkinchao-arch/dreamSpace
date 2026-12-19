package com.dreamspace.admin.operations;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Exercises the complete source chain in a new schema, never the business schema. */
@EnabledIfEnvironmentVariable(named="DS_POSTGRES_TEST",matches="true")
class MigrationChainPostgresTest {
  @Test void activeMigrationChainBuildsAnEmptySchemaAndOptionalSamplingCanBeReapplied() throws Exception {
    String url=System.getenv().getOrDefault("DS_TEST_DATABASE_URL","jdbc:postgresql://127.0.0.1:5432/dreamspace_dev");
    String user=System.getenv().getOrDefault("DS_TEST_DATABASE_USER","wing");
    String password=System.getenv().getOrDefault("DS_TEST_DATABASE_PASSWORD","");
    var root=new JdbcTemplate(new DriverManagerDataSource(url,user,password));
    String schema="ds_chain_test_"+UUID.randomUUID().toString().replace("-","");
    root.execute("create schema "+schema);
    try {
      var jdbc=new JdbcTemplate(new DriverManagerDataSource(url+(url.contains("?")?"&":"?")+"currentSchema="+schema,user,password));
      Path project=Path.of("").toAbsolutePath();
      while(!Files.isDirectory(project.resolve("database/migrations")))project=project.getParent();
      List<Path> files;
      try(var paths=Files.list(project.resolve("database/migrations"))){
        files=paths.filter(path->path.toString().endsWith(".sql")).sorted(Comparator.comparingInt(path->Integer.parseInt(path.getFileName().toString().split("__")[0].substring(1)))).toList();
      }
      Set<Integer> versions=new HashSet<>();
      for(Path file:files){
        assertTrue(versions.add(Integer.parseInt(file.getFileName().toString().split("__")[0].substring(1))));
        // pgcrypto is an installation concern; never create/drop a database-wide extension in a schema test.
        String sql=Files.readString(file).replace("CREATE EXTENSION IF NOT EXISTS pgcrypto;","");
        assertDoesNotThrow(()->jdbc.execute(sql),file.getFileName().toString());
      }
      assertEquals("text",jdbc.queryForObject("select data_type from information_schema.columns where table_schema=? and table_name='task_attempts' and column_name='upstream_request_id'",String.class,schema));
      assertEquals(0,jdbc.queryForObject("select count(*) from operations_instance_metric_samples",Integer.class));
      jdbc.execute(Files.readString(project.resolve("database/migrations/V32__operations_instance_metric_samples.sql")));
      assertEquals(3,jdbc.queryForObject("select count(*) from plans",Integer.class));
    } finally {
      if(schema.matches("ds_chain_test_[0-9a-f]{32}"))root.execute("drop schema "+schema+" cascade");
    }
  }
}
