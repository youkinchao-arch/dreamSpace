package com.dreamspace.user.profile;

import com.dreamspace.user.operations.InspirationController;
import com.dreamspace.shared.storage.ObjectStorage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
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

  @Test void freeTagsAreDiscoverableOnlyWithTheUnmodifiedPublicPromptAndNeverBecomeSystemTags() {
    UUID id = published(owner);
    UUID task = jdbc.queryForObject("select a.task_id from generation_assets a join inspiration_items i on i.asset_id=a.id where i.id=?",UUID.class,id);
    jdbc.update("insert into generation_task_tags(task_id,tag_id,position) select ?,id,0 from inspiration_tags where slug='design'",task);
    jdbc.update("""
        insert into generation_tag_analyses(task_id,settings_version,status,attempts,tags)
        values(?,2,'succeeded',1,array['夜景','暖色调','胶片感'])
        """,task);
    var expected = List.of("夜景","暖色调","胶片感");
    var home = new PersonalHomeService(jdbc);
    var query = new GalleryQuery(null,24,null,null);
    var own = home.creations(owner,query).items().getFirst();
    assertEquals(expected, own.aiTags());
    assertEquals("design",own.tags().getFirst().get("slug"));
    assertTrue(home.creations(other,query).items().isEmpty());
    assertEquals(List.of(),authors.inspirationDetail(id,k->true).get("ai_tags"));
    assertTrue(authors.works(owner,null,24).items().getFirst().aiTags().isEmpty());
    assertTrue(authors.inspirationFeed("recommended",null,"胶片感",null,24).items().isEmpty());
    assertTrue(authors.inspirationTagSuggestions("recommended","胶片感",10).isEmpty());
    jdbc.update("update generation_tasks set prompt='PUBLIC PROMPT' where id=?",task);
    var detail = authors.inspirationDetail(id,k->true);
    assertEquals(expected,detail.get("ai_tags"));
    assertFalse(detail.containsKey("ai_tags_json"));
    assertEquals(detail,authors.inspirationFeed("recommended",null,null,null,24).items().getFirst());
    assertEquals(expected,authors.works(owner,null,24).items().getFirst().aiTags());
    var social = new com.dreamspace.user.social.SocialService(jdbc);
    social.like(other,id,true);
    social.favorite(other,id,true);
    for (var saved : List.of(social.saved(other,"liked",query),social.saved(other,"favorites",query),social.published(owner,query))) {
      assertEquals(expected,saved.items().getFirst().aiTags());
      assertEquals(own.tags(),saved.items().getFirst().tags());
    }
    var likedDetail = authors.inspirationDetail(id,k->true);
    for (String term : List.of("胶片感"," #胶片感","＃ 胶片","片感","夜景","暖色调")) {
      assertEquals(List.of(likedDetail),authors.inspirationFeed("recommended",null,term,null,24).items(),term);
      assertEquals(1,authors.inspirationTagSuggestions("photography",term,10).size(),term);
    }
    assertEquals(List.of(Map.of("source","ai","name","胶片感")),authors.inspirationTagSuggestions("recommended","胶片感",10));
    assertTrue(authors.inspirationFeed("recommended","胶片感",null,null,24).items().isEmpty());
    assertTrue(authors.inspirationFeed("portrait",null,"胶片感",null,24).items().isEmpty());
    assertTrue(authors.inspirationTagSuggestions("portrait","胶片感",10).isEmpty());
    assertEquals(0,jdbc.queryForObject("select count(*) from inspiration_tags where name='胶片感'",Integer.class));
    assertEquals(1,jdbc.queryForObject("select count(*) from generation_task_tags",Integer.class));
    jdbc.update("update generation_tasks set is_private=true where id=?",task);
    assertThrows(ResponseStatusException.class,()->authors.inspirationDetail(id,k->true));
    assertTrue(social.saved(other,"liked",query).items().isEmpty());
    assertTrue(authors.inspirationFeed(null,null,"胶片感",null,24).items().isEmpty());
    assertTrue(authors.inspirationTagSuggestions(null,"胶片感",10).isEmpty());
  }

  @Test void combinedSearchKeepsSystemFiltersExactAndDeduplicatesLabelsAndWorksBeforePaging() {
    UUID pinned = published(owner), next = published(other);
    UUID design = jdbc.queryForObject("select id from inspiration_tags where slug='design'", UUID.class);
    jdbc.update("update generation_tasks set prompt='PUBLIC PROMPT'");
    jdbc.update("update inspiration_items set title='Film 公开标题',sort_order=8 where id=?",pinned);
    jdbc.update("""
        insert into generation_task_tags(task_id,tag_id,position)
        select a.task_id,?,0 from generation_assets a join inspiration_items i on a.id=i.asset_id where i.id=?
        """,design,pinned);
    jdbc.update("""
        insert into generation_tag_analyses(task_id,settings_version,status,attempts,tags)
        select a.task_id,2,'succeeded',1,case when i.id=? then array['Film','Film Framing','设计','晴天']
          else array['film','设计','湖边','50%_\\'] end
        from generation_assets a join inspiration_items i on a.id=i.asset_id
        """,pinned);
    var first = authors.inspirationFeed(null,null,"＃ fiLM",null,1);
    assertEquals(pinned,first.items().getFirst().get("id"));
    assertNotNull(first.nextCursor());
    var second = authors.inspirationFeed(null,null,"film",first.nextCursor(),1);
    assertEquals(next,second.items().getFirst().get("id"));
    assertNull(second.nextCursor());
    assertEquals(2,authors.inspirationFeed(null,null,"#设计",null,24).items().size());
    assertEquals(List.of(pinned),authors.inspirationFeed(null,design.toString(),"#film",null,24)
        .items().stream().map(row->row.get("id")).toList());
    var suggestions = authors.inspirationTagSuggestions(null,"＃Film",12);
    assertEquals(2,suggestions.size());
    assertEquals("film",suggestions.getFirst().get("name").toString().toLowerCase(java.util.Locale.ROOT));
    assertEquals(suggestions.subList(0,1),authors.inspirationTagSuggestions(null,"film",1));
    var system = authors.inspirationTagSuggestions(null,"#设计",12);
    assertEquals(1,system.size());
    assertEquals(design,system.getFirst().get("id"));
    for (String term : List.of("_","%","\\")) {
      assertEquals(List.of(next),authors.inspirationFeed(null,null,term,null,24).items().stream().map(row->row.get("id")).toList());
      assertEquals(List.of(Map.of("source","ai","name","50%_\\")),authors.inspirationTagSuggestions(null,term,8));
    }
    for (String term : List.of("设计湖边","设计 湖边","设计,湖边")) {
      assertTrue(authors.inspirationFeed(null,null,term,null,24).items().isEmpty());
      assertTrue(authors.inspirationTagSuggestions(null,term,8).isEmpty());
    }
    assertEquals(0,jdbc.queryForObject("select count(*) from credit_transactions",Integer.class));
  }

  @Test void suggestionsAndFeedExcludeEveryInvisibleAnalysisOnTheNextRead() {
    var id = published(owner);
    jdbc.update("update generation_tasks set prompt='PUBLIC PROMPT'");
    jdbc.update("""
        insert into generation_tag_analyses(task_id,settings_version,status,attempts,tags)
        select id,2,'succeeded',1,array['雪山湖边倒影','高山云雾','日出光线'] from generation_tasks
        """);
    for (String condition : List.of("generation_tasks set is_private=true", "inspiration_items set publish_status='off_shelf'",
        "inspiration_items set publish_status='draft'", "inspiration_items set review_status='pending'",
        "generation_assets set review_status='rejected'", "generation_assets set storage_deleted_at=now()",
        "inspiration_items set public_prompt='edited'", "generation_tag_analyses set status='failed',tags='{}'")) {
      assertEquals(id,authors.inspirationFeed(null,null,"湖边",null,24).items().getFirst().get("id"));
      assertEquals(3,authors.inspirationTagSuggestions(null,"",8).size());
      jdbc.update("update "+condition);
      assertTrue(authors.inspirationTagSuggestions(null,"",8).isEmpty(),condition);
      assertTrue(authors.inspirationTagSuggestions(null,"#倒影",8).isEmpty(),condition);
      assertTrue(authors.inspirationFeed(null,null,"湖边",null,24).items().isEmpty(),condition);
      jdbc.update("update generation_tasks set is_private=false");
      jdbc.update("update inspiration_items set publish_status='published',review_status='approved',public_prompt='PUBLIC PROMPT'");
      jdbc.update("update generation_assets set review_status='approved',storage_deleted_at=null");
      jdbc.update("update generation_tag_analyses set status='succeeded',tags=array['雪山湖边倒影','高山云雾','日出光线']");
    }
    assertThrows(ResponseStatusException.class,()->authors.inspirationTagSuggestions(null,"#"+"x".repeat(120),8));
    assertThrows(ResponseStatusException.class,()->authors.inspirationFeed(null,null,"＃"+"x".repeat(120),null,24));
  }

  @Test void titleIsReadAfterPublicationWithManualPriorityAndSeparateOwnerVisibility() {
    UUID id = published(owner);
    var query = new GalleryQuery(null,24,null,null);
    var home = new PersonalHomeService(jdbc);
    var social = new com.dreamspace.user.social.SocialService(jdbc);
    social.like(other,id,true);
    social.favorite(other,id,true);
    jdbc.update("update inspiration_items set title='' where id=?",id);
    jdbc.update("update generation_tasks set prompt='PUBLIC PROMPT'");
    assertEquals("",authors.inspirationDetail(id,k->true).get("title"));
    assertEquals("",home.creations(owner,query).items().getFirst().title());
    jdbc.update("""
        insert into generation_tag_analyses(task_id,settings_version,status,attempts,tags,title)
        select id,1,'succeeded',1,array['花园','春天','水彩'],'春日花园' from generation_tasks
        """);
    java.util.function.Consumer<String> publicTitle = expected -> {
      var results = authors.inspirationFeed("photography",null,"春日",null,24).items();
      assertEquals(expected.equals("春日花园") ? List.of(authors.inspirationDetail(id,k->true)) : List.of(),results);
      assertEquals(expected,authors.feed().getFirst().get("title"));
      assertEquals(expected,authors.inspirationDetail(id,k->true).get("title"));
      assertEquals(expected,authors.works(owner,null,24).items().getFirst().title());
      assertEquals(expected,social.saved(other,"liked",query).items().getFirst().title());
      assertEquals(expected,social.saved(other,"favorites",query).items().getFirst().title());
      assertEquals(expected,social.published(owner,query).items().getFirst().title());
    };
    publicTitle.accept("春日花园");
    assertEquals("春日花园",home.creations(owner,query).items().getFirst().title());
    assertTrue(home.creations(other,query).items().isEmpty());
    jdbc.update("update inspiration_items set public_prompt='redacted'");
    publicTitle.accept("");
    assertEquals("春日花园",home.creations(owner,query).items().getFirst().title());
    jdbc.update("update inspiration_items set title='已命名'");
    publicTitle.accept("已命名");
    assertEquals("已命名",home.creations(owner,query).items().getFirst().title());
    jdbc.update("update inspiration_items set public_prompt='PUBLIC PROMPT'");
    publicTitle.accept("已命名");
    for (String blank : List.of("   ","　","\t\n","\u00a0")) {
      jdbc.update("update inspiration_items set title=?",blank);
      publicTitle.accept("春日花园");
    }
    assertTrue(authors.inspirationFeed("portrait",null,"春日",null,24).items().isEmpty());
    assertTrue(authors.inspirationTagSuggestions(null,"春日",10).isEmpty());
    jdbc.update("update generation_tasks set is_private=true");
    assertTrue(authors.inspirationFeed(null,null,"春日",null,24).items().isEmpty());
    assertThrows(ResponseStatusException.class,()->authors.inspirationDetail(id,k->true));
    assertEquals("春日花园",home.creations(owner,query).items().getFirst().title());
    jdbc.update("update generation_tasks set is_private=false");
    jdbc.update("update generation_tag_analyses set title=null");
    publicTitle.accept("");
    assertEquals("",home.creations(owner,query).items().getFirst().title());
    assertEquals(0,jdbc.queryForObject("select count(*) from credit_transactions",Integer.class));
  }

  @Test void sharedDetailUsesInspirationIdAndFeedProjectionWithoutExposingStorageOrPersonalFields() {
    var visible = published(owner);
    var asset = jdbc.queryForObject("select asset_id from inspiration_items where id=?",UUID.class,visible);
    var task = jdbc.queryForObject("select task_id from generation_assets where id=?",UUID.class,asset);
    jdbc.update("insert into generation_task_tags(task_id,tag_id,position) select ?,id,1 from inspiration_tags where slug='design'",task);
    var item = authors.inspirationDetail(visible,key -> key.equals("internal/"+asset));
    assertEquals(authors.inspirationFeed("recommended",null,null,null,1).items().getFirst(),item);
    assertEquals("PUBLIC PROMPT",item.get("public_prompt"));
    assertTrue(item.get("tags").toString().contains("design"));
    assertEquals("/api/user/inspirations/"+asset+"/image",item.get("image_url"));
    assertFalse(item.toString().contains("SECRET"));
    assertFalse(item.toString().contains("internal/"));
    assertNull(item.get("model_id"));
    assertNull(item.get("model_name"));
    for (var field : List.of("object_key","email","user_id","task_id","sort_order","created_at","image_parameters",
        "reference_object_key","image_pricing_snapshot","charged_points","taskChargedPoints","reserved_points","image_quote_id"))
      assertFalse(item.containsKey(field),field);
    assertEquals(404,assertThrows(ResponseStatusException.class, () -> authors.inspirationDetail(visible,key -> false)).getStatusCode().value());
    assertThrows(ResponseStatusException.class, () -> authors.inspirationDetail(asset,key -> true));
    assertThrows(ResponseStatusException.class, () -> authors.inspirationDetail(task,key -> true));
    jdbc.update("update inspiration_items set publish_status='off_shelf' where id=?",visible);
    assertThrows(ResponseStatusException.class, () -> authors.inspirationDetail(visible,key -> true));
    assertEquals(0,jdbc.queryForObject("select count(*) from credit_transactions",Integer.class));
  }

  @Test void sharedDetailRejectsAllHiddenStatesBeforeAnyStorageAccess() {
    for (var id : List.of(UUID.randomUUID(),
        work(owner,true,"published","approved","approved",false,false),
        work(owner,false,"off_shelf","approved","approved",false,false),
        work(owner,false,"draft","approved","approved",false,false),
        work(owner,false,"published","pending","approved",false,false),
        work(owner,false,"published","approved","rejected",false,false),
        work(owner,false,"published","approved","approved",true,false))) {
      var error = assertThrows(ResponseStatusException.class, () ->
          authors.inspirationDetail(id, key -> fail("must not access storage")));
      assertEquals(404,error.getStatusCode().value());
    }
    var retained = work(owner,false,"published","approved","approved",false,true);
    assertEquals(retained,authors.inspirationDetail(retained,key -> true).get("id"));
  }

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

  @Test void discoveryFeedFiltersByCategorySearchAndTag() {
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
    assertEquals(2, authors.inspirationFeed("recommended", null, "山野", null, 24).items().size());
    assertEquals(2, authors.inspirationFeed("推荐", null, "public prompt", null, 24).items().size());
    assertTrue(authors.inspirationFeed("recommended", null, "SECRET", null, 24).items().isEmpty());
    assertEquals("portrait", authors.inspirationTagSuggestions("recommended","人像摄影",12).getFirst().get("slug"));
    assertEquals("design", authors.inspirationTagSuggestions("design","des",12).getFirst().get("slug"));
    assertTrue(authors.inspirationTagSuggestions("design","人像摄影",12).isEmpty());
    assertEquals(2, authors.inspirationTagSuggestions(null,"",12).size());
    assertEquals(List.of(portrait), authors.inspirationFeed("recommended", null, "人像摄影", null, 24)
        .items().stream().map(row -> row.get("id")).toList());
    jdbc.update("update inspiration_items set title='人像摄影参考' where id=?", design);
    assertEquals(List.of(portrait), authors.inspirationFeed("recommended", portraitTag.toString(), null, null, 24)
        .items().stream().map(row -> row.get("id")).toList());
    assertTrue(authors.inspirationFeed("design", portraitTag.toString(), null, null, 24).items().isEmpty());
    assertEquals(2, authors.inspirationFeed("recommended", null, "人像摄影", null, 24).items().size());
  }

  @Test void discoveryFeedRejectsInvalidParametersAndTreatsWildcardsLiterally() {
    assertThrows(ResponseStatusException.class, () -> authors.inspirationFeed("unknown", null, null, null, 24));
    assertThrows(ResponseStatusException.class, () -> authors.inspirationFeed(null, null, "x".repeat(121), null, 24));
    assertThrows(ResponseStatusException.class, () -> authors.inspirationFeed(null, null, null, "%%%", 24));
    assertThrows(ResponseStatusException.class, () -> authors.inspirationTagSuggestions("unknown","",8));
    assertThrows(ResponseStatusException.class, () -> authors.inspirationFeed(null,null,null,null,49));
    assertTrue(authors.inspirationTagSuggestions("recommended","",8).isEmpty());
    UUID match = published(owner);
    published(other);
    jdbc.update("update inspiration_items set title=? where id=?", "海报_100%\\样例", match);
    for (String term : List.of("_", "%", "\\")) {
      assertEquals(List.of(match), authors.inspirationFeed("recommended",null,term,null,24)
          .items().stream().map(row -> row.get("id")).toList());
    }
  }

  @Test void disabledAndUnavailableTagsDoNotLeakThroughSearchSuggestionsOrWorks() {
    UUID id = published(owner);
    UUID tag = jdbc.queryForObject("select id from inspiration_tags where slug='anime'", UUID.class);
    jdbc.update("""
        insert into generation_task_tags(task_id,tag_id,position)
        select a.task_id,?,0 from generation_assets a join inspiration_items i on i.asset_id=a.id where i.id=?
        """, tag, id);
    assertEquals(1, authors.inspirationTagSuggestions(null,"动画",8).size());
    assertEquals(1, authors.works(owner,null,24).items().getFirst().tags().size());
    jdbc.update("update inspiration_tags set status='disabled' where id=?",tag);
    assertTrue(authors.inspirationTagSuggestions(null,"",8).isEmpty());
    assertTrue(authors.works(owner,null,24).items().getFirst().tags().isEmpty());
    assertEquals(List.of(), authors.inspirationFeed("recommended",null,null,null,24).items().getFirst().get("tags"));
    for (String term : List.of("动漫","动画","anime")) {
      assertTrue(authors.inspirationFeed("recommended",null,term,null,24).items().isEmpty());
      assertTrue(authors.inspirationFeed(null,term,null,null,24).items().isEmpty());
    }
    assertTrue(authors.inspirationFeed(null,tag.toString(),null,null,24).items().isEmpty());
    jdbc.update("update inspiration_tags set status='active' where id=?",tag);
    for (String condition : List.of("generation_tasks set is_private=true", "inspiration_items set publish_status='off_shelf'",
        "inspiration_items set review_status='pending'", "generation_assets set review_status='rejected'",
        "generation_assets set storage_deleted_at=now()")) {
      jdbc.update("update " + condition);
      assertTrue(authors.inspirationTagSuggestions(null,"",8).isEmpty(),condition);
      assertTrue(authors.inspirationFeed("recommended",null,null,null,24).items().isEmpty(),condition);
      jdbc.update("update generation_tasks set is_private=false");
      jdbc.update("update inspiration_items set publish_status='published',review_status='approved'");
      jdbc.update("update generation_assets set review_status='approved',storage_deleted_at=null");
    }
    assertEquals(0,jdbc.queryForObject("select count(*) from credit_transactions",Integer.class));
  }

  @Test void discoveryCursorFollowsEditorialOrderAndHandlesTiesNullDatesAndNewerWorks() {
    for (int i=0; i<27; i++) published(owner);
    jdbc.update("update inspiration_items set created_at='2026-11-25 01:00:00+00'");
    UUID pinned = published(other), undated = published(other), last = published(other);
    jdbc.update("update inspiration_items set sort_order=5,published_at='2026-10-10 01:00:00+00' where id=?",pinned);
    jdbc.update("update inspiration_items set published_at=null where id in (?,?)",undated,last);
    jdbc.update("update inspiration_items set created_at=created_at-interval '2 days' where id=?",last);
    var first = authors.inspirationFeed("recommended",null,null,null,24);
    assertEquals(pinned,first.items().getFirst().get("id"));
    assertEquals(24,first.items().size());
    assertFalse(first.items().getFirst().containsKey("sort_order"));
    assertFalse(first.items().getFirst().containsKey("created_at"));
    UUID newer = published(other);
    jdbc.update("update inspiration_items set published_at=now() where id=?",newer);
    var second = authors.inspirationFeed("recommended",null,null,first.nextCursor(),5);
    assertEquals(undated,second.items().getLast().get("id"));
    var third = authors.inspirationFeed("recommended",null,null,second.nextCursor(),5);
    assertEquals(1,third.items().size());
    assertEquals(last,third.items().getFirst().get("id"));
    assertNull(third.nextCursor());
    var ids = new HashSet<>();
    for (var page : List.of(first,second,third)) for (var row : page.items()) assertTrue(ids.add(row.get("id")));
    assertEquals(30, ids.size());
    assertFalse(ids.contains(newer));
  }
}
