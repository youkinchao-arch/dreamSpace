package com.dreamspace.user.generation;

import static org.junit.jupiter.api.Assertions.*;
import com.dreamspace.shared.credits.GenerationSettlementService;
import com.dreamspace.shared.storage.LocalObjectStorage;
import com.dreamspace.shared.storage.StorageProperties;
import com.dreamspace.shared.video.VideoMaterials;
import com.dreamspace.shared.video.VideoMaterialLink;
import com.dreamspace.shared.security.CredentialCipher;
import java.io.ByteArrayInputStream;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named="DS_POSTGRES_TEST",matches="true")
class PricingBillingPostgresTest {
  JdbcTemplate root,jdbc; String schema; TransactionTemplate tx; UUID user; ImagePricingService pricing; GenerationTaskService tasks;
  @BeforeEach void setup() throws Exception {
    String url=System.getenv().getOrDefault("DS_TEST_DATABASE_URL","jdbc:postgresql://127.0.0.1:5432/dreamspace_dev");
    String name=System.getenv().getOrDefault("DS_TEST_DATABASE_USER","wing"),password=System.getenv().getOrDefault("DS_TEST_DATABASE_PASSWORD","");
    root=new JdbcTemplate(new DriverManagerDataSource(url,name,password));schema="ds_pricing_user_test_"+UUID.randomUUID().toString().replace("-","");
    root.execute("create schema "+schema);var ds=new DriverManagerDataSource(url+"?currentSchema="+schema,name,password);
    jdbc=new JdbcTemplate(ds);tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
    Path path=Path.of("").toAbsolutePath();while(!Files.isDirectory(path.resolve("database/migrations")))path=path.getParent();
    try(var files=Files.list(path.resolve("database/migrations"))) {
      for(Path file:files.filter(p->p.toString().endsWith(".sql")).sorted(Comparator.comparingInt(p->Integer.parseInt(p.getFileName().toString().split("__")[0].substring(1)))).toList())
        jdbc.execute(Files.readString(file).replace("CREATE EXTENSION IF NOT EXISTS pgcrypto;",""));
    }
    user=UUID.randomUUID();jdbc.update("insert into users(id,email,password_hash) values(?,?,'test')",user,user+"@test.invalid");
    jdbc.update("insert into credit_accounts(user_id,available_points) values(?,100)",user);
    UUID plan=jdbc.queryForObject("select id from plan_versions limit 1",UUID.class);
    for(int points:new int[]{25,75}) {
      UUID sub=UUID.randomUUID();jdbc.update("insert into subscriptions(id,user_id,plan_version_id,plan_code_snapshot,price_cents,granted_points) values(?,?,?,'TEST',1000,?)",sub,user,plan,points);
      jdbc.update("insert into credit_grants(subscription_id,user_id,granted_points) values(?,?,?)",sub,user,points);
    }
    pricing=new ImagePricingService(jdbc);tasks=new GenerationTaskService(jdbc,new ObjectMapper(),pricing);
  }
  @AfterEach void cleanup() {if(schema!=null&&schema.matches("ds_pricing_user_test_[0-9a-f]{32}"))root.execute("drop schema "+schema+" cascade");}
  GenerationTaskService.CreateTask request(String version) {return new GenerationTaskService.CreateTask("test prompt","1:1","4K",3,null,null,version);}
  @Test void privateVideoReferencesKeepOrderAndSupportBothDeploymentKeyFormats() {
    String key=Base64.getEncoder().encodeToString(new byte[32]);
    byte[] previous=new byte[32];
    Arrays.fill(previous,(byte)1);
    String old=Base64.getEncoder().encodeToString(previous);
    var json=new ObjectMapper();
    var single=new VideoMaterialService(jdbc,"",old,"");
    var rotated=new VideoMaterialService(jdbc,"",key,old);
    var decoder=new CredentialCipher(key,old);
    String first="https://cdn.example.com/one?signature=sensitive";
    String second="https://cdn.example.com/two";
    var items=List.of(new VideoMaterials.Item("video",null,first),new VideoMaterials.Item("image",null,second));
    var ticket=single.seal(items,json);
    assertFalse(ticket.contains("sensitive"));
    assertEquals(items,rotated.unseal(ticket,json));
    assertEquals(new VideoMaterials.Counts(1,1),new VideoMaterials(9,3).validate(items,"@视频1 @图片1"));
    assertThrows(IllegalArgumentException.class,()->VideoMaterialLink.check("https://192.168.0.1/media"));
    tx.executeWithoutResult(status->{
      UUID draft=UUID.randomUUID(),pub=UUID.randomUUID(),node=UUID.randomUUID();
      jdbc.update("insert into model_drafts(id,preset_code,preset_version,version) values(?,'V12',1,1)",draft);
      jdbc.update("""
          insert into model_draft_versions(draft_id,version,configuration,dimensions,price_count,missing_count,
            missing_config,changed_by,changes,request_id,request_digest)
          values(?,1,'{"protocol":"nyro_muse_video","fields":{"resolution":["720p"]},
            "modes":[{"id":"text","fields":{"ratio":["16:9"],"duration":["5"]}}]}',
            '{}',1,0,'{}','test','{}',gen_random_uuid(),repeat('a',64))
          """,draft);
      jdbc.update("insert into video_publications(id,draft_id,current_version,enabled) values(?,?,1,true)",pub,draft);
      jdbc.update("insert into video_publication_versions(publication_id,version,draft_id,draft_version,protocol,published_by) values(?,1,?,1,'nyro_muse_video','test')",pub,draft);
      jdbc.update("""
          insert into video_publication_nodes(id,publication_id,version,role,base_url,timeout_ms,encrypted_secret)
          values(?,?,1,'primary','https://video.invalid',5000,'fixture')
          """,node,pub);
      for (var media:List.of(single,rotated)) {
        UUID task=UUID.randomUUID();
        jdbc.update("""
            insert into generation_tasks(id,user_id,idempotency_key,prompt,aspect_ratio,resolution,status,reserved_points,
                request_fingerprint,media_type,video_publication_id,video_publication_version,video_quote_id,video_model_name,
                video_parameters,reference_count,clip_count,duration_seconds,image_count,image_cost_points)
            values(?,?,?,'test','16:9','720p','queued',3,repeat('f',64),'video',?,1,gen_random_uuid(),'test',
              '{"mode":"text","unit":"clip","points":3,"total":3,"spec":"720p","promotion":false,"durationSeconds":5,
              "materials":{"images":1,"videos":1}}',0,1,5,null,null)
            """,task,user,task.toString(),pub);
        jdbc.update("insert into video_jobs(task_id,publication_id,version,node_id) values(?,?,1,?)",task,pub,node);
        media.attach(user,task,items);
        var sealed=jdbc.queryForList("select encrypted_url from video_task_materials where task_id=? order by position",
            String.class,task);
        assertEquals(List.of(first,second),sealed.stream().map(decoder::decrypt).toList());
        assertFalse(sealed.toString().contains("sensitive"));
      }
    });
  }

  @Test void optionalVideoUploadsRespectWorkerVersionsOwnershipAndExpiry(@org.junit.jupiter.api.io.TempDir Path dir) {
    var storage=new LocalObjectStorage(new StorageProperties("local",dir.toString(),null,null));
    String key=Base64.getEncoder().encodeToString(new byte[32]);
    var media=new VideoMaterialService(jdbc,"https://studio.example.com",key,"");
    var files=new VideoMaterialFiles(jdbc,tx.getTransactionManager(),storage,media);
    assertFalse(media.ready());
    jdbc.update("insert into video_worker_capabilities(instance_id,ready,detail,supports_materials) values(gen_random_uuid(),true,'new',true)");
    assertTrue(media.ready());
    jdbc.update("insert into video_worker_capabilities(instance_id,ready,detail) values(gen_random_uuid(),true,'old')");
    assertFalse(media.ready());
    jdbc.update("update video_worker_capabilities set checked_at=now()-interval '95 seconds' where detail='old'");
    assertTrue(media.ready());
    byte[] png=Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/pXcAAAAASUVORK5CYII=");
    assertThrows(GenerationTaskService.InvalidTaskException.class,
        ()->files.upload(user,"video/mp4",png.length,new ByteArrayInputStream(png)));
    var uploaded=files.upload(user,"image/png",png.length,new ByteArrayInputStream(png));
    String path="video-reference/"+user+"/"+uploaded.uploadId();
    assertTrue(storage.exists(path));
    files.discard(UUID.randomUUID(),uploaded.uploadId());
    files.clean();
    assertTrue(storage.exists(path));
    files.discard(user,uploaded.uploadId());
    files.clean();
    files.clean();
    assertFalse(storage.exists(path));
    assertEquals(0,jdbc.queryForObject("select count(*) from video_material_uploads",Integer.class));
  }

  @Test void referenceMustBeAvailableOwnedAndUsableBeforeReservation(@org.junit.jupiter.api.io.TempDir Path rootDir) throws Exception {
    var storage = new LocalObjectStorage(new StorageProperties("local", rootDir.toString(), null, null));
    var options = new GenerationOptionsService(pricing) {
      boolean enabled;
      @Override public RouteStatus routeStatus() { return new RouteStatus(true, enabled); }
    };
    var references = new GenerationReferenceImageService(jdbc, storage, options, null);
    var service = new GenerationTaskService(jdbc, new ObjectMapper(), pricing, null, null, options);
    byte[] png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/pXcAAAAASUVORK5CYII=");
    assertThrows(GenerationOptionsService.ReferenceImageUnavailableException.class, () -> references.upload(user, png, null, null, null));
    options.enabled = true;
    var key = references.upload(user, png, null, null, null).referenceObjectKey();
    UUID id = UUID.fromString(key.substring("reference/".length()));
    try (var stream = references.get(user, id).stream()) { assertArrayEquals(png, stream.readAllBytes()); }
    UUID other = UUID.randomUUID();
    assertThrows(GenerationReferenceImageService.ReferenceImageNotFoundException.class, () -> references.get(other, id));
    var version = pricing.current().version();
    var edit = new GenerationTaskService.CreateTask("雪山夜景，约4:5竖版", "智能", "2K", 1, key, null, version, false, null, "medium", "jpeg", 100, "opaque");
    options.enabled = false;
    assertThrows(GenerationOptionsService.ReferenceImageUnavailableException.class, () -> tx.execute(s -> service.create(user,"disabled",edit)));
    options.enabled = true;
    var invalid = new GenerationTaskService.CreateTask("雪山夜景","智能","2K",1,"reference/"+UUID.randomUUID(),null,version);
    assertThrows(GenerationTaskService.ReferenceImageOwnershipException.class, () -> tx.execute(s -> service.create(user,"foreign",invalid)));
    assertEquals(0, jdbc.queryForObject("select count(*) from credit_transactions", Integer.class));
    var task = tx.execute(s -> service.create(user, "edit", edit));
    assertEquals("4:5", task.aspectRatio());
    assertEquals("1600x2000", task.imageParameters().size());
    assertEquals(edit.prompt(), task.prompt());
    assertEquals(key, task.referenceObjectKey());
    assertEquals(task.id(), tx.execute(s -> service.create(user, "edit", edit)).id());
    assertEquals(10L, jdbc.queryForObject("select frozen_points from credit_accounts where user_id=?",Long.class,user));
    assertTrue(jdbc.queryForObject("select expires_at is null from generation_reference_uploads where id=?",Boolean.class,id));
    assertThrows(GenerationReferenceImageService.ReferenceImageInUseException.class, () -> references.discard(user, id));
    var unbound = references.upload(user, png, null, null, null).referenceObjectKey();
    UUID unusedId = UUID.fromString(unbound.substring("reference/".length()));
    references.discard(user, unusedId);
    assertThrows(GenerationReferenceImageService.ReferenceImageNotFoundException.class, () -> references.get(user, unusedId));
  }

  @Test void anyRatioCanQueueWithoutChangingTextOrDoubleReserving() {
    var quote = new GenerationOptionsService(pricing).getAvailableOptions();
    String prefix = "约4:5竖版\n采用约4:5竖版\n";
    var cases = List.of(
        List.of(prefix + "雪".repeat(8000 - prefix.length()), "智能", "4:5", "2560x3200"),
        List.of("画幅 5:7，星空", "智能", "智能", "auto"),
        List.of("画幅 5:7，星空", "16:9", "16:9", "3840x2160"),
        List.of("夕阳", "123456789:987654321", "智能", "auto"),
        List.of("画幅 4:5，比例 5:7", "5:4", "智能", "auto"));
    for (var example : cases) {
      String key = UUID.randomUUID().toString();
      var req = new GenerationTaskService.CreateTask(example.get(0), example.get(1), "4K", 1, null, null, quote.pricingVersion());
      var task = tx.execute(s -> tasks.create(user, key, req));
      assertEquals("queued", task.status());
      assertEquals(example.get(0), task.prompt());
      assertEquals(example.get(2), task.aspectRatio());
      assertEquals(example.get(3), task.imageParameters().size());
      assertEquals(20, task.reservedPoints());
      assertEquals(task.id(), tx.execute(s -> tasks.create(user, key, req)).id());
    }
    assertEquals(5, jdbc.queryForObject("select count(*) from credit_transactions where type='reserve'", Integer.class));
    assertEquals(5, jdbc.queryForObject("select count(*) from outbox_events where event_type='generation.task.queued'", Integer.class));
    assertEquals(100L, jdbc.queryForObject("select frozen_points from credit_accounts where user_id=?", Long.class, user));
  }

  @Test void automaticSizePreservesSelectedTierFromQuoteThroughReviewAndReplay() {
    var quote = new GenerationOptionsService(pricing).getAvailableOptions();
    long available = 100;
    for (String tier : List.of("2K", "4K")) {
      int unit = quote.pointsByResolution().get(tier);
      var request = new GenerationTaskService.CreateTask("portrait", "智能", tier, 2, null, null,
          quote.pricingVersion(), false, null, "medium", "jpeg", 100, "opaque");
      var task = tx.execute(s -> tasks.create(user, tier, request));
      assertEquals(tier, task.resolution());
      assertEquals("智能", task.aspectRatio());
      assertEquals(new GenerationTaskService.ImageParameters("auto", "medium", "jpeg", 100, "opaque"), task.imageParameters());
      assertEquals(unit * 2L, task.reservedPoints());
      assertEquals(task.id(), tx.execute(s -> tasks.create(user, tier, request)).id());
      assertEquals(unit * 2L, jdbc.queryForObject("select frozen_points from credit_accounts where user_id=?", Long.class, user));
      for (int i = 0; i < 2; i++) {
        jdbc.update("insert into generation_assets(task_id,asset_index,object_key,review_status) values(?,?,?,?)",
            task.id(), i, "test/" + tier + "/" + i, i == 0 ? "approved" : "rejected");
      }
      jdbc.update("update generation_tasks set status='reviewing' where id=?", task.id());
      var settlement = new GenerationSettlementService(jdbc);
      settlement.settleReviewed(task.id());
      settlement.settleReviewed(task.id());
      available -= unit;
      assertEquals(unit, tasks.require(user, task.id()).chargedPoints());
      assertEquals(available, jdbc.queryForObject("select available_points from credit_accounts where user_id=?", Long.class, user));
      assertEquals(0L, jdbc.queryForObject("select frozen_points from credit_accounts where user_id=?", Long.class, user));
    }
  }

  @Test void quoteMatchesReservationAndPartialReviewUsesOriginalSnapshotAfterRepricing() {
    var options=new GenerationOptionsService(pricing).getAvailableOptions();assertEquals(20,options.pointsByResolution().get("4K"));
    var task=tx.execute(s->tasks.create(user,"first",request(options.pricingVersion())));assertEquals(60,task.reservedPoints());
    jdbc.update("update image_pricing_config set standard_4k_points=90,revision=revision+1");
    assertEquals(task.id(),tx.execute(s->tasks.create(user,"first",request(options.pricingVersion()))).id());
    assertThrows(GenerationTaskService.PricingChangedException.class,()->tx.execute(s->tasks.create(user,"stale",request(options.pricingVersion()))));
    assertEquals(1,jdbc.queryForObject("select count(*) from generation_tasks",Integer.class));
    for(int i=0;i<3;i++)jdbc.update("insert into generation_assets(task_id,asset_index,object_key,review_status) values(?,?,?,?)",task.id(),i,"test/"+i,i==2?"rejected":"approved");
    jdbc.update("update generation_tasks set status='reviewing' where id=?",task.id());
    var settlement=new GenerationSettlementService(jdbc);settlement.settleReviewed(task.id());settlement.settleReviewed(task.id());
    assertEquals(40,tasks.require(user,task.id()).chargedPoints());
    assertEquals(60,jdbc.queryForObject("select available_points from credit_accounts where user_id=?",Integer.class,user));
    assertEquals(0,jdbc.queryForObject("select frozen_points from credit_accounts where user_id=?",Integer.class,user));
    assertEquals(40,jdbc.queryForObject("select sum(consumed_points)::int from credit_grants",Integer.class));
    assertEquals(1,jdbc.queryForObject("select count(*) from credit_transactions where type='charge'",Integer.class));
  }
  @Test void promotionsIncludeStartExcludeEndAndChangeTheQuoteTokenWithoutSaving() {
    Instant start=Instant.parse("2026-11-26T01:00:00Z"),end=start.plusSeconds(60);
    jdbc.update("update image_pricing_config set promo_2k_points=3,promo_4k_points=6,promo_starts_at=?,promo_ends_at=?",start.atOffset(ZoneOffset.UTC),end.atOffset(ZoneOffset.UTC));
    var before=new ImagePricingService(jdbc,Clock.fixed(start.minusNanos(1),ZoneOffset.UTC)).current();
    var atStart=new ImagePricingService(jdbc,Clock.fixed(start,ZoneOffset.UTC)).current();
    var atEnd=new ImagePricingService(jdbc,Clock.fixed(end,ZoneOffset.UTC)).current();
    assertEquals(20,before.points4k());assertEquals(6,atStart.points4k());assertEquals(20,atEnd.points4k());
    assertNotEquals(before.version(),atStart.version());assertEquals(before.version(),atEnd.version());
  }
}
