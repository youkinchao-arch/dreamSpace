package com.dreamspace.worker;

import static com.dreamspace.worker.VideoGateway.Outcome.*;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.*;
import com.dreamspace.shared.video.VideoMaterials.Item;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.LinkedBlockingQueue;
import org.junit.jupiter.api.*;

class VideoGatewayTest {
  private final ObjectMapper json = new ObjectMapper();
  private final VideoGateway api = new VideoGateway(json);
  private HttpServer http;
  private String origin;
  private record Answer(int status,String body) {}
  private record Request(String method,String path,String auth,String async,JsonNode body) {}
  private final Queue<Answer> replies = new LinkedBlockingQueue<>();
  private final Queue<Request> received = new LinkedBlockingQueue<>();

  @BeforeEach void open() throws IOException {
    http = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
    origin = "http://127.0.0.1:"+http.getAddress().getPort();
    http.createContext("/", exchange -> {
      try (exchange) {
        var headers = exchange.getRequestHeaders();
        received.add(new Request(exchange.getRequestMethod(),exchange.getRequestURI().getPath(),
            headers.getFirst("Authorization"),headers.getFirst("X-DashScope-Async"),json.readTree(exchange.getRequestBody())));
        Answer next = replies.remove();
        byte[] data = next.body().getBytes(StandardCharsets.UTF_8);
        if(exchange.getRequestURI().getPath().endsWith("/content"))
          exchange.getResponseHeaders().set("Content-Type","video/mp4");
        exchange.sendResponseHeaders(next.status(),data.length);
        exchange.getResponseBody().write(data);
      }
    });
    http.start();
  }

  @AfterEach void close() { http.stop(0); }

  private VideoGateway.Node node(boolean vidu) {
    return new VideoGateway.Node(origin+"/gateway",vidu?"vidu_video":"bailian_video",5000,"fixture");
  }

  @Test void orderedInputsUseOnlyTheSelectedProvidersFields() throws Exception {
    String first="https://cdn.example.com/1.jpg?sig=opaque";
    String clip="https://cdn.example.com/a.mp4";
    String second="https://cdn.example.com/2.png";
    var refs=List.of(new Item("image",null,first),new Item("video",null,clip),new Item("image",null,second));
    for (boolean muse:List.of(true,false)) {
      var node=new VideoGateway.Node(origin,muse?"nyro_muse_video":"nyro_h3_video",5000,"fixture");
      var req=new VideoGateway.Request("text","@图片2 @视频1","16:9","720p",20,null,null,refs);
      replies.add(new Answer(200,"{\"id\":\"video_1\"}"));
      assertEquals(ACCEPTED,api.send(node,api.submit(node,req)).state());
      var sent=received.remove();
      assertEquals("/v1/videos",sent.path);
      String prefix=muse?"reference_":"";
      assertEquals(json.valueToTree(List.of(first,second)),sent.body.get(prefix+"images"));
      assertEquals(json.valueToTree(List.of(clip)),sent.body.get(prefix+"videos"));
      assertEquals(7,sent.body.size());
      assertFalse(req.toString().contains(first));
      assertThrows(IOException.class,()->api.submit(node,
          new VideoGateway.Request("text","@图片3","16:9","720p",20,null,null,refs)));
      assertThrows(IOException.class,()->api.submit(node,
          new VideoGateway.Request("text","test","16:9","720p",20,null,"other-model",refs)));
      assertThrows(IOException.class,()->api.submit(node(false),req));
    }
  }

  @Test void videoTasksFetchOnlyTheAuthenticatedReceiptContent(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
    for (boolean h3:List.of(true,false)) {
      String model=h3?"MiniMax-H3-nsfw":"Muse Video 2.0";
      var n=new VideoGateway.Node(origin+"/gateway",h3?"nyro_h3_video":"nyro_muse_video",5000,"fixture");
      for (int seconds:List.of(3,4,5,10,19,20,21,29,30,31)) {
        var input=new VideoGateway.Request("text","landscape","9:16","720p",seconds,null);
        if (h3?seconds!=20 && seconds!=30:seconds<4 || seconds>30) {
          assertThrows(IOException.class,()->api.submit(n,input));
          continue;
        }
        replies.add(new Answer(200,"{\"id\":\"video_1\",\"status\":\"queued\"}"));
        var ack=api.send(n,api.submit(n,input));
        assertEquals(ACCEPTED,ack.state());
        var req=received.remove();
        assertEquals("POST",req.method);
        assertEquals("/gateway/v1/videos",req.path);
        assertEquals("Bearer fixture",req.auth);
        assertNull(req.async);
        assertEquals(json.valueToTree(Map.of("model",model,"duration",seconds,"resolution","720p",
            "aspect_ratio","9:16","prompt","landscape")),req.body);
      }
      assertThrows(IOException.class,()->api.submit(n,new VideoGateway.Request("text","a","16:9","1080p",30,null)));
      assertThrows(IOException.class,()->api.submit(n,new VideoGateway.Request("single","a","16:9","720p",30,"photo")));
      for (var status:List.of("queued","in_progress","failed","completed")) {
        replies.add(new Answer(200,"{\"id\":\"video_1\",\"status\":\""+status+"\",\"url\":\"https://foreign.invalid/private\"}"));
        var answer=api.poll(n,"video_1");
        var poll=received.remove();
        assertEquals("GET",poll.method);
        assertEquals("Bearer fixture",poll.auth);
        assertEquals("/gateway/v1/videos/video_1",poll.path);
        if(!status.equals("completed")) {
          assertEquals(status.equals("failed")?FAILED:RUNNING,answer.state());
          continue;
        }
        assertEquals(LOCATED,answer.state());
        assertEquals(origin+poll.path+"/content",answer.url());
        var target=dir.resolve(h3?"first.mp4":"second.mp4");
        assertThrows(IOException.class,()->api.download(n,"video_1",origin+"/different",target));
        assertThrows(IOException.class,()->api.download(n,"..",answer.url(),target));
        assertThrows(IOException.class,()->api.download(n,"video_2",answer.url(),target));
        replies.add(new Answer(200,"video"));
        api.download(n,"video_1",answer.url(),target);
        var transfer=received.remove();
        assertEquals("GET",transfer.method);
        assertEquals("/gateway/v1/videos/video_1/content",transfer.path);
        assertEquals("Bearer fixture",transfer.auth);
        assertEquals("video",java.nio.file.Files.readString(target));
      }
      replies.add(new Answer(429,"{\"error\":{}}"));
      assertEquals(UNKNOWN,api.poll(n,"video_1").state());
      replies.add(new Answer(200,"{\"id\":\"other\",\"status\":\"completed\"}"));
      assertEquals(UNKNOWN,api.poll(n,"video_1").state());
      replies.add(new Answer(200,"{\"status\":\"queued\"}"));
      assertEquals(UNKNOWN,api.send(n,api.submit(n,new VideoGateway.Request("text","a","16:9","720p",30,null))).state());
      assertEquals(List.of("GET","GET","POST"),received.stream().map(Request::method).toList());
      received.clear();
    }
  }

  @Test void happyHorseUsesSeparateModelsAndOnlyTextSendsAnExplicitRatio() throws Exception {
    var n = node(false);
    for (String mode : List.of("single","text")) {
      boolean picture = mode.equals("single");
      String data = picture?"data:image/jpeg;base64,AAAA":null;
      replies.add(new Answer(202,"{\"output\":{\"task_id\":\"job_1\"}}"));
      var submit = api.submit(n,new VideoGateway.Request(mode,"scene","9:16","720p",5,data));
      assertEquals(ACCEPTED,api.send(n,submit).state());
      var request = received.remove();
      assertEquals("POST",request.method);
      assertEquals("/gateway/api/v1/services/aigc/video-generation/video-synthesis",request.path);
      assertEquals("Bearer fixture",request.auth);
      assertEquals("enable",request.async);
      assertEquals(picture?"happyhorse-1.0-i2v":"happyhorse-1.0-t2v",request.body.path("model").asText());
      assertEquals("720P",request.body.at("/parameters/resolution").asText());
      assertEquals(data,request.body.at("/input/img_url").textValue());
      assertEquals(picture?null:"9:16",request.body.at("/parameters/ratio").textValue());
    }
    replies.add(new Answer(200,"{\"output\":{\"task_id\":\"other\",\"task_status\":\"FAILED\"}}"));
    assertEquals(UNKNOWN,api.poll(n,"job_1").state());
    assertEquals("/gateway/api/v1/tasks/job_1",received.remove().path);
    assertThrows(IOException.class,()->api.poll(n,"bad/receipt"));
  }

  @Test void onlyExplicitRetryableNonAcceptanceAllowsFailover() throws Exception {
    var n = node(true);
    var request = api.submit(n,new VideoGateway.Request("first","scene","16:9","1080p",10,"data:image/png;base64,AAAA"));
    String refusal = "{\"accepted\":false,\"code\":\"BUSY\",\"retryable\":true}";
    replies.add(new Answer(429,refusal));
    assertEquals(BUSY,api.send(n,request).state());
    var wire = received.remove();
    assertEquals("/gateway/ent/v2/img2video",wire.path);
    assertEquals("Token fixture",wire.auth);
    assertNull(wire.async);
    assertEquals("viduq4-preview",wire.body.path("model").asText());
    assertEquals("1080p",wire.body.path("resolution").asText());
    assertEquals(1,wire.body.path("images").size());
    assertFalse(wire.body.path("audio").asBoolean(true));
    replies.add(new Answer(503,refusal));
    replies.add(new Answer(429,"{}"));
    replies.add(new Answer(429,refusal.replace("{","{\"task_id\":\"later\",")));
    replies.add(new Answer(400,refusal));
    for (var state : List.of(UNKNOWN,UNKNOWN,UNKNOWN,DECLINED)) assertEquals(state,api.send(n,request).state());
    assertThrows(IOException.class,()->api.submit(n,new VideoGateway.Request("text","scene","16:9","720p",5,null)));
  }

  @Test void exactlyOneSameOriginResultWithExpiryIsRequired() throws Exception {
    var n = node(true);
    String file = "{\"url\":\""+origin+"/result.mp4?token=abc\",\"expires_at\":\"2030-01-01T00:00:00Z\"}";
    String body = "{\"task_id\":\"ok\",\"state\":\"success\",\"creations\":[%s]}";
    replies.add(new Answer(200,body.formatted(file)));
    var reply = api.poll(n,"ok");
    assertEquals(LOCATED,reply.state());
    assertFalse(reply.toString().contains("token"));
    assertEquals("/gateway/ent/v2/tasks/ok/creations",received.remove().path);
    for (String f : List.of("",file+","+file,file.replace("expires_at","x"),file.replace(origin,"https://elsewhere.invalid"))) {
      replies.add(new Answer(200,body.formatted(f)));
      assertEquals(INVALID,api.poll(n,"ok").state());
    }
    for (String url : List.of("https://example.org:443/a","https://user@example.org/a","https://example.org/a#fragment",
        "http://example.org/a","https://example.org.invalid/a"))
      assertFalse(VideoGateway.allowed("https://example.org",url));
  }
}
