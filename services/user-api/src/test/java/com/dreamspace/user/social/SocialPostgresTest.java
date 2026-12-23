package com.dreamspace.user.social;

import com.dreamspace.user.profile.GalleryQuery;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="DS_POSTGRES_TEST", matches="true")
class SocialPostgresTest {
  JdbcTemplate jdbc, root; String schema; UUID owner, other, inspiration; SocialService social;
  @BeforeEach void setup() throws Exception {
    String url=System.getenv().getOrDefault("DS_TEST_DATABASE_URL","jdbc:postgresql://127.0.0.1:5432/dreamspace_dev"), user=System.getenv().getOrDefault("DS_TEST_DATABASE_USER","wing"), password=System.getenv().getOrDefault("DS_TEST_DATABASE_PASSWORD","");
    root=new JdbcTemplate(new DriverManagerDataSource(url,user,password)); schema="ds_social_test_"+UUID.randomUUID().toString().replace("-",""); root.execute("create schema "+schema);
    jdbc=new JdbcTemplate(new DriverManagerDataSource(url+"?currentSchema="+schema,user,password)); Path path=Path.of("").toAbsolutePath(); while(!Files.isDirectory(path.resolve("database/migrations"))) path=path.getParent();
    try(var files=Files.list(path.resolve("database/migrations"))) { for(Path f:files.filter(p->p.toString().endsWith(".sql")).sorted(java.util.Comparator.comparingInt(p->Integer.parseInt(p.getFileName().toString().split("__")[0].substring(1)))).toList()) jdbc.execute(Files.readString(f).replace("CREATE EXTENSION IF NOT EXISTS pgcrypto;","")); }
    owner=user("owner"); other=user("other"); inspiration=work(owner); social=new SocialService(jdbc);
  }
  @AfterEach void cleanup(){if(schema!=null&&schema.matches("ds_social_test_[0-9a-f]{32}"))root.execute("drop schema "+schema+" cascade");}
  UUID user(String label){UUID id=UUID.randomUUID();jdbc.update("insert into users(id,email,password_hash,nickname) values(?,?,'test',?)",id,label+"@test.invalid",label);jdbc.update("insert into credit_accounts(user_id) values(?)",id);return id;}
  UUID work(UUID uid){UUID task=UUID.randomUUID(),asset=UUID.randomUUID(),id=UUID.randomUUID();jdbc.update("insert into generation_tasks(id,user_id,idempotency_key,prompt,aspect_ratio,resolution,image_count,status,is_private) values(?,?,?,'public','1:1','2K',1,'succeeded',false)",task,uid,task.toString());jdbc.update("insert into generation_assets(id,task_id,asset_index,object_key,review_status) values(?,?,0,?,'approved')",asset,task,"internal/"+asset);jdbc.update("insert into inspiration_items(id,asset_id,title,public_prompt,category,publish_status,review_status) values(?,?,'title','prompt','摄影','published','approved')",id,asset);return id;}
  @Test void likesFavoritesAreUniqueIdempotentAndVisibilityBound(){
    var first=social.like(other,inspiration,true); assertTrue(first.liked()); assertEquals(1,first.likeCount());
    assertEquals(1,social.like(other,inspiration,true).likeCount()); assertTrue(social.like(other,inspiration,false).likeCount()==0);
    assertTrue(social.favorite(other,inspiration,true).favorited()); assertTrue(social.favorite(other,inspiration,true).favorited());
    var saved=social.saved(other,"favorites", new GalleryQuery(null, 24, null, null)); assertEquals(1,saved.items().size()); assertEquals(inspiration,saved.items().getFirst().id());
    jdbc.update("update inspiration_items set publish_status='off_shelf' where id=?",inspiration); assertThrows(ResponseStatusException.class,()->social.status(other,inspiration)); assertTrue(social.saved(other,"favorites", new GalleryQuery(null, 24, null, null)).items().isEmpty());
  }
  @Test void deletingInspirationClearsRelationsAndFollowCannotSelfFollow(){
    social.like(other,inspiration,true); social.favorite(other,inspiration,true); assertThrows(ResponseStatusException.class,()->social.follow(owner,owner,true));
    assertTrue(social.follow(other,owner,true).following()); assertTrue(social.follow(other,owner,true).following()); assertEquals(1,social.followStatus(owner,owner).followerCount());
    jdbc.update("delete from inspiration_items where id=?",inspiration); assertEquals(0,jdbc.queryForObject("select count(*) from inspiration_likes",Integer.class)); assertEquals(0,jdbc.queryForObject("select count(*) from inspiration_favorites",Integer.class));
    var page=social.following(other,null,24); assertEquals(1,page.items().size()); assertEquals(owner,page.items().getFirst().id());
  }
  @Test void savedCursorUsesTheInteractionTimeEvenWhenPublicationWasMuchEarlier() {
    UUID older = work(owner);
    jdbc.update("update inspiration_items set published_at='2026-01-01T00:00:00Z'");
    for (String kind : List.of("liked", "favorites")) {
      String table = kind.equals("liked") ? "inspiration_likes" : "inspiration_favorites";
      jdbc.update("insert into " + table + "(user_id,inspiration_id,created_at) values "
          + "(?,?,'2026-02-02T00:00:00Z'),(?,?,'2026-02-01T00:00:00Z')", other, inspiration, other, older);
      var first = social.saved(other, kind, new GalleryQuery(null, 1, null, null));
      assertEquals(2, first.total());
      assertEquals(inspiration, first.items().getFirst().id());
      assertNotNull(first.nextCursor());
      var second = social.saved(other, kind, new GalleryQuery(first.nextCursor(), 1, null, null));
      assertEquals(2, second.total());
      assertEquals(1, second.items().size(), kind);
      assertEquals(older, second.items().getFirst().id());
      assertNull(second.nextCursor());
    }
  }

  @Test void allInspirationListsCountVisibleWorksAcrossPagesAndFilterBeforePaging() {
    var from = Instant.parse("2026-01-01T00:00:00Z");
    var to = Instant.parse("2026-01-02T00:00:00Z");
    var expected = new HashSet<UUID>();
    expected.add(inspiration);
    for (int i = 0; i < 26; i++) expected.add(work(owner));
    UUID previous = work(owner), end = work(owner), hidden = work(owner), privateWork = work(owner);
    jdbc.update("update inspiration_items set published_at='2026-01-01T00:00:00Z'");
    jdbc.update("update inspiration_items set published_at=null,created_at='2026-01-01T23:59:59.999999Z' where id=?", inspiration);
    jdbc.update("update inspiration_items set published_at='2025-12-31T23:59:59.999999Z' where id=?", previous);
    jdbc.update("update inspiration_items set published_at='2026-01-02T00:00:00Z' where id=?", end);
    for (String table : List.of("inspiration_likes", "inspiration_favorites")) {
      jdbc.update("insert into " + table + "(user_id,inspiration_id,created_at) select ?,id,'2026-03-01T00:00:00Z' from inspiration_items", other);
    }
    jdbc.update("update inspiration_items set publish_status='off_shelf' where id=?", hidden);
    jdbc.update("update generation_tasks t set is_private=true from generation_assets a join inspiration_items i "
        + "on i.asset_id=a.id where a.task_id=t.id and i.id=?", privateWork);
    var all = new GalleryQuery(null, 24, null, null);
    assertEquals(0, social.published(other, all).total());
    assertEquals(0, social.saved(owner, "liked", all).total());
    for (String kind : List.of("published", "liked", "favorites")) {
      java.util.function.Function<GalleryQuery, SocialService.SavedPage> read = kind.equals("published")
          ? q -> social.published(owner, q) : q -> social.saved(other, kind, q);
      assertEquals(29, read.apply(all).total(), kind);
      var first = read.apply(new GalleryQuery(null, 24, from, to));
      assertEquals(27, first.total(), kind);
      assertEquals(24, first.items().size());
      assertNotNull(first.nextCursor());
      var second = read.apply(new GalleryQuery(first.nextCursor(), 24, from, to));
      assertEquals(27, second.total(), kind);
      assertEquals(3, second.items().size());
      assertNull(second.nextCursor());
      var seen = new HashSet<UUID>();
      for (var page : List.of(first, second)) for (var item : page.items()) assertTrue(seen.add(item.id()));
      assertEquals(expected, seen, kind);
      assertEquals(1, read.apply(new GalleryQuery(null, 24, null, from)).total());
      assertEquals(1, read.apply(new GalleryQuery(null, 24, to, null)).total());
      var empty = read.apply(new GalleryQuery(null, 24, to.plusSeconds(1), null));
      assertTrue(empty.items().isEmpty());
      assertEquals(0, empty.total());
      assertNull(empty.nextCursor());
    }
  }

  @Test void pagingIsStableAndInvalidInputsFailClosed(){
    for(int i=0;i<30;i++) work(owner); var first=social.saved(other,"liked", new GalleryQuery(null, 24, null, null)); assertTrue(first.items().isEmpty());
    assertThrows(ResponseStatusException.class,()->social.saved(other,"bad", new GalleryQuery(null, 24, null, null))); assertThrows(ResponseStatusException.class,()->social.saved(other,"liked", new GalleryQuery("%%%", 24, null, null))); assertThrows(ResponseStatusException.class,()->social.following(other,null,49));
  }
}
