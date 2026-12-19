package com.dreamspace.user.social;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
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
    var saved=social.saved(other,"favorites",null,24); assertEquals(1,saved.items().size()); assertEquals(inspiration,saved.items().getFirst().id());
    jdbc.update("update inspiration_items set publish_status='off_shelf' where id=?",inspiration); assertThrows(ResponseStatusException.class,()->social.status(other,inspiration)); assertTrue(social.saved(other,"favorites",null,24).items().isEmpty());
  }
  @Test void deletingInspirationClearsRelationsAndFollowCannotSelfFollow(){
    social.like(other,inspiration,true); social.favorite(other,inspiration,true); assertThrows(ResponseStatusException.class,()->social.follow(owner,owner,true));
    assertTrue(social.follow(other,owner,true).following()); assertTrue(social.follow(other,owner,true).following()); assertEquals(1,social.followStatus(owner,owner).followerCount());
    jdbc.update("delete from inspiration_items where id=?",inspiration); assertEquals(0,jdbc.queryForObject("select count(*) from inspiration_likes",Integer.class)); assertEquals(0,jdbc.queryForObject("select count(*) from inspiration_favorites",Integer.class));
    var page=social.following(other,null,24); assertEquals(1,page.items().size()); assertEquals(owner,page.items().getFirst().id());
  }
  @Test void pagingIsStableAndInvalidInputsFailClosed(){
    for(int i=0;i<30;i++) work(owner); var first=social.saved(other,"liked",null,24); assertTrue(first.items().isEmpty());
    assertThrows(ResponseStatusException.class,()->social.saved(other,"bad",null,24)); assertThrows(ResponseStatusException.class,()->social.saved(other,"liked","%%%",24)); assertThrows(ResponseStatusException.class,()->social.following(other,null,49));
  }
}
