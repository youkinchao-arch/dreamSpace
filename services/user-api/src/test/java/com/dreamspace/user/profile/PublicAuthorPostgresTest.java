package com.dreamspace.user.profile;

import com.dreamspace.user.operations.InspirationController;
import com.dreamspace.shared.storage.ObjectStorage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@EnabledIfEnvironmentVariable(named="DS_POSTGRES_TEST",matches="true")
class PublicAuthorPostgresTest {
  JdbcTemplate jdbc,root; String schema; UUID owner,other; PublicAuthorService authors;
  @BeforeEach void setup() throws Exception {
    String url=System.getenv().getOrDefault("DS_TEST_DATABASE_URL","jdbc:postgresql://127.0.0.1:5432/dreamspace_dev");
    String user=System.getenv().getOrDefault("DS_TEST_DATABASE_USER","wing"),password=System.getenv().getOrDefault("DS_TEST_DATABASE_PASSWORD","");
    root=new JdbcTemplate(new DriverManagerDataSource(url,user,password)); schema="ds_author_test_"+UUID.randomUUID().toString().replace("-",""); root.execute("create schema "+schema);
    jdbc=new JdbcTemplate(new DriverManagerDataSource(url+"?currentSchema="+schema,user,password));
    Path path=Path.of("").toAbsolutePath(); while(!Files.isDirectory(path.resolve("database/migrations"))) path=path.getParent();
    try(var files=Files.list(path.resolve("database/migrations"))) {
      for(Path f:files.filter(p->p.toString().endsWith(".sql")).sorted(java.util.Comparator.comparingInt(p->Integer.parseInt(p.getFileName().toString().split("__")[0].substring(1)))).toList())
        jdbc.execute(Files.readString(f).replace("CREATE EXTENSION IF NOT EXISTS pgcrypto;",""));
    }
    owner=user("山野创作者");other=user(null);authors=new PublicAuthorService(jdbc);
  }
  @AfterEach void cleanup() { if(schema!=null&&schema.matches("ds_author_test_[0-9a-f]{32}"))root.execute("drop schema "+schema+" cascade"); }
  UUID user(String name) { UUID id=UUID.randomUUID(); jdbc.update("insert into users(id,email,password_hash,nickname,biography) values(?,?,'not-login',?,'公开简介')",id,id+"@example.invalid",name);return id; }
  UUID work(UUID uid,boolean privacy,String publish,String review,String assetReview,boolean storageDeleted,boolean taskDeleted) {
    UUID task=UUID.randomUUID(),asset=UUID.randomUUID(),id=UUID.randomUUID();
    jdbc.update("insert into generation_tasks(id,user_id,idempotency_key,prompt,aspect_ratio,resolution,image_count,status,is_private,deleted_at) values(?,?,?,'SECRET ORIGINAL PROMPT','9:16','4K',1,'succeeded',?,case when ? then now() end)",task,uid,task.toString(),privacy,taskDeleted);
    jdbc.update("insert into generation_assets(id,task_id,asset_index,object_key,review_status,storage_deleted_at) values(?,?,0,?,?,case when ? then now() end)",asset,task,"internal/"+asset,assetReview,storageDeleted);
    jdbc.update("insert into inspiration_items(id,asset_id,title,public_prompt,category,aspect_ratio,resolution,image_count,publish_status,review_status,published_at) values(?,?,'公开标题','PUBLIC PROMPT','摄影','9:16','4K',1,?,?,'2026-11-26 10:00:00+08')",id,asset,publish,review);
    return id;
  }
  UUID published(UUID uid) {return work(uid,false,"published","approved","approved",false,false);}

  @Test void publicViewsUseOnlyRecordedSettingsAndPerImageMetadata() {
    UUID id=published(owner);
    assertNull(authors.feed().getFirst().get("quality"));
    assertNull(authors.works(owner,null,24).items().getFirst().outputFormat());
    jdbc.update("""
        update generation_tasks set image_parameters='{"quality":"high","outputFormat":"webp","size":"2160x3840","internal":"SECRET"}',
          reference_object_key='SECRET-REFERENCE' where user_id=?
        """,owner);
    jdbc.update("update generation_assets set pixel_width=2160,pixel_height=3840,content_type='image/webp'");
    var feed=authors.feed().getFirst();
    assertEquals("high",feed.get("quality"));
    assertEquals("webp",feed.get("output_format"));
    assertEquals(2160,feed.get("pixel_width"));
    assertFalse(feed.toString().contains("SECRET"));
    var work=authors.works(owner,null,24).items().getFirst();
    assertEquals("high",work.quality());
    assertEquals(3840,work.pixelHeight());
    assertEquals("webp",work.outputFormat());
    var home=new PersonalHomeService(jdbc);
    assertEquals("image/webp",home.creations(owner, new GalleryQuery(null, 24, null, null)).items().getFirst().contentType());
    assertTrue(home.creations(other, new GalleryQuery(null, 24, null, null)).items().isEmpty());
    var social=new com.dreamspace.user.social.SocialService(jdbc);
    social.like(other,id,true);
    social.favorite(other,id,true);
    for(var page:java.util.List.of(social.saved(other,"liked", new GalleryQuery(null, 12, null, null)),
        social.saved(other,"favorites", new GalleryQuery(null, 12, null, null)),social.published(owner, new GalleryQuery(null, 12, null, null)))) {
      var item=page.items().getFirst();
      assertEquals("high",item.quality());
      assertEquals("webp",item.outputFormat());
      assertEquals(2160,item.pixelWidth());
      assertEquals("PUBLIC PROMPT",item.publicPrompt());
      assertFalse(item.toString().contains("SECRET"));
    }
  }

  @Test void feedAndAuthorWorksUseOriginalTaskOwnerAndOnlyPublicPrompt() {
    UUID id=published(owner);published(other);
    var feed=authors.feed();var item=feed.stream().filter(i->id.equals(i.get("id"))).findFirst().orElseThrow();
    assertEquals(owner,item.get("author_id"));assertEquals("山野创作者",item.get("author_nickname"));assertEquals("PUBLIC PROMPT",item.get("public_prompt"));
    assertFalse(item.containsKey("category"));
    assertFalse(item.toString().contains("SECRET"));assertFalse(item.toString().contains("internal/"));assertFalse(item.containsKey("task_id"));assertFalse(item.containsKey("email"));
    var page=authors.works(owner,null,24);assertEquals(1,page.total());assertEquals(id,page.items().getFirst().id());assertEquals("PUBLIC PROMPT",page.items().getFirst().publicPrompt());
    assertEquals(1,authors.profile(owner).publishedCount());assertEquals("公开简介",authors.profile(owner).biography());assertFalse(authors.profile(other).nickname().contains("@"));
    jdbc.update("update inspiration_items set image_count=null,aspect_ratio=null,resolution=null where id=?",id);
    assertNull(authors.works(owner,null,24).items().getFirst().imageCount());
    assertNull(authors.works(owner,null,24).items().getFirst().resolution());
  }
  @Test void visibilityExcludesPrivateUnpublishedRejectedPendingAndRemovedStorageButRetainsPublishedDeletedTask() {
    UUID visible=published(owner),retained=work(owner,false,"published","approved","approved",false,true);
    work(owner,true,"published","approved","approved",false,false);work(owner,false,"off_shelf","approved","approved",false,false);
    work(owner,false,"draft","approved","approved",false,false);work(owner,false,"published","pending","approved",false,false);
    work(owner,false,"published","approved","rejected",false,false);work(owner,false,"published","approved","approved",true,false);
    var page=authors.works(owner,null,24);assertEquals(java.util.Set.of(visible,retained),new HashSet<>(page.items().stream().map(PublicAuthorService.Work::id).toList()));
    assertEquals(2,authors.profile(owner).publishedCount());assertEquals(2,authors.feed().size());
  }
  @Test void removalAndPrivacyTakeEffectOnTheNextReadWithoutDeletingTasksOrLedgers() {
    UUID id=published(owner);UUID task=jdbc.queryForObject("select task_id from generation_assets a join inspiration_items i on i.asset_id=a.id where i.id=?",UUID.class,id);
    jdbc.update("update inspiration_items set publish_status='off_shelf' where id=?",id);assertEquals(0,authors.works(owner,null,24).total());
    jdbc.update("update inspiration_items set publish_status='published' where id=?",id);assertEquals(1,authors.works(owner,null,24).total());
    jdbc.update("update generation_tasks set is_private=true where id=?",task);assertEquals(0,authors.profile(owner).publishedCount());assertTrue(authors.feed().isEmpty());
    assertEquals(1,jdbc.queryForObject("select count(*) from generation_tasks",Integer.class));assertEquals(0,jdbc.queryForObject("select count(*) from credit_transactions",Integer.class));
  }
  @Test void keysetPaginationHandlesSamePublishTimesAndNewPublications() {
    for(int i=0;i<29;i++)published(owner);
    var first=authors.works(owner,null,24);assertEquals(24,first.items().size());assertNotNull(first.nextCursor());
    UUID newest=published(owner);jdbc.update("update inspiration_items set published_at=now() where id=?",newest);
    var second=authors.works(owner,first.nextCursor(),24);assertEquals(5,second.items().size());assertNull(second.nextCursor());
    var ids=new HashSet<>(first.items().stream().map(PublicAuthorService.Work::id).toList());assertTrue(second.items().stream().noneMatch(i->ids.contains(i.id())||i.id().equals(newest)));
    assertEquals(newest,authors.works(owner,null,24).items().getFirst().id());
  }
  @Test void invalidIdsPagingAndMissingAvatarFailClosedAndEmptyAuthorIsSafe() {
    assertEquals(0,authors.profile(owner).publishedCount());assertTrue(authors.works(owner,null,24).items().isEmpty());
    assertThrows(ResponseStatusException.class,()->authors.profile(UUID.randomUUID()));assertThrows(ResponseStatusException.class,()->authors.works(UUID.randomUUID(),null,24));
    assertThrows(ResponseStatusException.class,()->authors.works(owner,"%%%",24));assertThrows(ResponseStatusException.class,()->authors.works(owner,"x".repeat(181),24));
    assertThrows(ResponseStatusException.class,()->authors.works(owner,null,49));assertThrows(ResponseStatusException.class,()->authors.works(owner,null,0));
    assertThrows(ResponseStatusException.class,()->authors.avatarKey(owner));
  }
  @Test void publicAvatarMetadataUsesEndpointRatherThanStorageKeyAndReadsDoNotWriteIdentity() {
    published(owner);jdbc.update("update users set avatar_object_key='user-avatars/internal.png' where id=?",owner);
    assertEquals("/api/user/authors/"+owner+"/avatar",authors.profile(owner).avatarUrl());assertEquals("user-avatars/internal.png",authors.avatarKey(owner));
    var feed=new InspirationController(jdbc,mock(ObjectStorage.class)).list();assertEquals("no-store",feed.getHeaders().getCacheControl());
    assertFalse(feed.getBody().toString().contains("user-avatars/"));assertEquals(0,jdbc.queryForObject("select count(*) from user_profile_audits",Integer.class));
  }

  @Test void discoveryFeedFiltersByCategorySearchAndTagAndReturnsStableCursor() {
    UUID design = published(owner), portrait = published(owner);
    UUID designTask = jdbc.queryForObject("select a.task_id from generation_assets a join inspiration_items i on i.asset_id=a.id where i.id=?", UUID.class, design);
    UUID portraitTask = jdbc.queryForObject("select a.task_id from generation_assets a join inspiration_items i on i.asset_id=a.id where i.id=?", UUID.class, portrait);
    UUID designTag = jdbc.queryForObject("select id from inspiration_tags where slug='design'", UUID.class);
    UUID portraitTag = jdbc.queryForObject("select id from inspiration_tags where slug='portrait'", UUID.class);
    jdbc.update("insert into generation_task_tags(task_id,tag_id,position) values(?,?,0)", designTask, designTag);
    jdbc.update("insert into generation_task_tags(task_id,tag_id,position) values(?,?,0)", portraitTask, portraitTag);
    jdbc.update("update inspiration_items set category='设计',title='海报设计' where id=?", design);
    jdbc.update("update inspiration_items set category='人像',title='人物肖像' where id=?", portrait);
    var byCategory = authors.inspirationFeed("design", null, null, null, 24);
    assertEquals(List.of(design), byCategory.items().stream().map(row -> row.get("id")).toList());
    assertEquals("设计", byCategory.items().getFirst().get("category"));
    assertEquals("design", ((java.util.Map<?,?>) ((List<?>) byCategory.items().getFirst().get("tags")).getFirst()).get("slug"));
    assertEquals(List.of(portrait), authors.inspirationFeed("portrait", "portrait", "人物", null, 24).items().stream().map(row -> row.get("id")).toList());
    assertEquals(List.of(design), authors.inspirationFeed(null, null, "海报", null, 24).items().stream().map(row -> row.get("id")).toList());
  }

  @Test void discoveryFeedRejectsInvalidParametersAndTagSuggestionsMatchAliases() {
    assertThrows(ResponseStatusException.class, () -> authors.inspirationFeed("unknown", null, null, null, 24));
    assertThrows(ResponseStatusException.class, () -> authors.inspirationFeed(null, null, "x".repeat(121), null, 24));
    assertThrows(ResponseStatusException.class, () -> authors.inspirationFeed(null, null, null, "%%%", 24));
    assertEquals("portrait", authors.inspirationTagSuggestions("人像摄影", 12).getFirst().get("slug"));
    assertEquals("design", authors.inspirationTagSuggestions("des", 12).getFirst().get("slug"));
  }
}
