package com.dreamspace.worker;

import com.dreamspace.shared.images.ImageAdapter;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.apache.hc.core5.http2.nio.command.PingCommand;
import org.apache.hc.core5.reactor.Command;
import org.apache.hc.core5.reactor.ssl.SSLIOSession;
import org.apache.hc.core5.reactor.ssl.TlsDetails;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** A real HTTP peer on loopback. No user configuration or external service is consulted. */
class ImageGatewayTransportTest {
  private static final String MODEL="完全无限制-Qwen-2.1";
  private static final String LINK="https://cdn.invalid/result?signature=private";
  private static final String LINK_BODY="{\"data\":[{\"url\":\""+LINK+"\"}]}";
  private final ObjectMapper json=new ObjectMapper();
  private final List<Upload> posts=new CopyOnWriteArrayList<>();
  private final List<String> actions=new CopyOnWriteArrayList<>();
  private final CountDownLatch finish=new CountDownLatch(1);
  private HttpServer server;
  private String origin;
  private record Upload(String method,String path,com.sun.net.httpserver.Headers headers,byte[] body) {}
  private interface Reply { void send(HttpExchange exchange) throws IOException; }

  private void listen(Reply reply) throws IOException {
    server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
    origin="http://127.0.0.1:"+server.getAddress().getPort();
    server.createContext("/",exchange->{
      try(exchange) {
        posts.add(new Upload(exchange.getRequestMethod(),exchange.getRequestURI().getRawPath(),
            exchange.getRequestHeaders(),exchange.getRequestBody().readAllBytes()));
        exchange.getResponseHeaders().add("Content-Type","application/json");
        exchange.getResponseHeaders().add("X-Request-Id","rid-123");
        reply.send(exchange);
      }
    });
    server.start();
  }

  @AfterEach void close() {
    finish.countDown();
    if (server!=null) server.stop(0);
  }

  private static void respond(HttpExchange exchange,int status,String body) throws IOException {
    byte[] bytes=body.getBytes(StandardCharsets.UTF_8);
    exchange.sendResponseHeaders(status,bytes.length);
    exchange.getResponseBody().write(bytes);
  }

  private static byte[] picture(int edge) throws IOException {
    var image=new java.awt.image.BufferedImage(edge,edge,java.awt.image.BufferedImage.TYPE_INT_RGB);
    var random=new Random(2027);
    for (int y=0;y<edge;y++) for (int x=0;x<edge;x++) image.setRGB(x,y,random.nextInt());
    var out=new ByteArrayOutputStream();
    assertTrue(javax.imageio.ImageIO.write(image,"PNG",out));
    return out.toByteArray();
  }

  private HttpImageProvider provider(HttpImageProvider.Download download) {
    return new HttpImageProvider(json,null,null,download,uri->uri.toString().startsWith(origin+"/"));
  }

  private ImageProvider.Result generate(int timeout,boolean failGet) throws Exception {
    var endpoint=new ImageProvider.Endpoint("I33","primary","test","openai_images",origin,
        "fixture",MODEL,timeout,"relay_image","I33");
    var task=new ImageProvider.Request("云","默认","默认",1,"task:0","auto",null,null,null,null,List.of(),0,
        (code,id,urls)->{
          assertEquals(200,code);
          assertEquals("rid-123",id);
          assertEquals(List.of(LINK),urls);
          actions.add("receipt");
        });
    return provider((uri,ms)->{
      actions.add("download");
      if (failGet) throw new java.net.SocketTimeoutException(LINK);
      return picture(20);
    }).generate(endpoint,task);
  }

  @Test void routingRequiresTheExactSecureGateway() {
    assertTrue(ImageGatewayTransport.supports(URI.create("https://sapi.nyro.lol/v1/images/generations")));
    for (String address:List.of("http://sapi.nyro.lol","https://sapi.nyro.lol:444",
        "https://sapi.nyro.lol.invalid","https://other.invalid"))
      assertFalse(ImageGatewayTransport.supports(URI.create(address)));
  }

  @Test void pingOnlyAfterH2NegotiationWithAtMostOneOutstandingFrame() throws Exception {
    var session=mock(SSLIOSession.class);
    var transport=new ImageGatewayTransport();
    when(session.isOpen()).thenReturn(true);
    when(session.getTlsDetails()).thenReturn(new TlsDetails(mock(javax.net.ssl.SSLSession.class),"http/1.1"));
    transport.connected(session);
    transport.keepAlive();
    verify(session,never()).enqueue(any(),any());
    when(session.getTlsDetails()).thenReturn(new TlsDetails(mock(javax.net.ssl.SSLSession.class),"h2"));
    transport.connected(session);
    transport.keepAlive();
    transport.keepAlive();
    var command=org.mockito.ArgumentCaptor.forClass(PingCommand.class);
    verify(session).enqueue(command.capture(),eq(Command.Priority.IMMEDIATE));
    var handler=command.getValue().getHandler();
    handler.consumeResponse(handler.getData());
    transport.keepAlive();
    verify(session,times(2)).enqueue(any(PingCommand.class),eq(Command.Priority.IMMEDIATE));
  }

  @Test void exceptionDataCannotLeakIntoTaskDetailsOrAttemptIds() {
    for (var id:List.of("sk-fixture",LINK,"id\r\nother","a".repeat(129))) {
      var failure=new ImageTransportFailure(new java.net.SocketException("Connection reset "+LINK),200,id);
      assertNull(failure.getCause());
      assertNull(failure.requestId);
      assertEquals("image_transport:read_body:reset",failure.getMessage());
      assertFalse(failure.description().contains("private"));
    }
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(booleans={false,true})
  void onePostThenReceiptBeforeDownload(boolean failGet) throws Exception {
    listen(exchange->respond(exchange,200,LINK_BODY));
    if (failGet) {
      var failure=assertThrows(HttpImageProvider.ResultRetrievalException.class,()->generate(3000,true));
      assertTrue(failure.saved);
      assertNotNull(failure.downloadFailure);
      assertFalse(failure.diagnostic().contains("private"));
    } else assertEquals(20,generate(3000,false).images().getFirst().height());
    assertEquals(List.of("receipt","download"),actions);
    assertEquals(1,posts.size());
    var upload=posts.getFirst();
    assertEquals("POST",upload.method());
    assertEquals("/v1/images/generations",upload.path());
    assertEquals("Bearer fixture",upload.headers().getFirst("Authorization"));
    assertEquals("task:0",upload.headers().getFirst("Idempotency-Key"));
    assertEquals(List.of(String.valueOf(upload.body().length)),upload.headers().get("Content-Length"));
    assertEquals(json.valueToTree(Map.of("model",MODEL,"prompt","云","n",1)),json.readTree(upload.body()));
  }

  @Test void headerLossNeverReplaysOrStartsRetrieval() throws Exception {
    listen(exchange->{});
    var failure=assertThrows(ImageTransportFailure.class,()->generate(3000,false));
    assertNull(failure.status);
    assertTrue(failure.getMessage().startsWith("image_transport:await_headers:"));
    assertFalse(GenerationTaskConsumer.canFailOver(failure));
    assertEquals(1,posts.size());
    assertTrue(actions.isEmpty());
  }

  @Test void noRedirectEvenForTemporary307WithCredentials() throws Exception {
    listen(exchange->{
      exchange.getResponseHeaders().set("Location",origin+"/elsewhere");
      respond(exchange,307,"{}");
    });
    var rejected=assertThrows(HttpImageProvider.ResultRetrievalException.class,()->generate(3000,false));
    assertEquals(307,rejected.httpStatus());
    assertFalse(GenerationTaskConsumer.canFailOver(rejected));
    assertEquals(1,posts.size());
  }

  @Test void explicitRejectionStillUsesTheExistingFailoverPolicy() throws Exception {
    listen(exchange->respond(exchange,429,"{\"error\":{\"code\":\"rate_limit_exceeded\"}}"));
    var rejected=assertThrows(HttpImageProvider.PublishedRejection.class,()->generate(3000,false));
    assertTrue(GenerationTaskConsumer.canFailOver(rejected));
    assertEquals("rid-123",rejected.requestId());
    assertEquals(1,posts.size());
  }

  @Test void invalidEnvelopeIsNotReportedAsANetworkReset() throws Exception {
    listen(exchange->respond(exchange,200,"{\"data\":[],\"other\":\"private\"}"));
    var invalid=assertThrows(HttpImageProvider.ResultRetrievalException.class,()->generate(3000,false));
    assertEquals("relay_image_invalid_response",invalid.diagnostic());
    assertTrue(actions.isEmpty());
    assertEquals(1,posts.size());
  }

  @Test void editStreamsTheWholeReferenceAndDecodesLargeInlineResults() throws Exception {
    var bytes=picture(350);
    var encoded=Base64.getEncoder().encodeToString(bytes);
    listen(exchange->respond(exchange,200,"{\"data\":[{\"b64_json\":\""+encoded+"\"}]}"));
    var endpoint=new ImageProvider.Endpoint("I33","primary","test","openai_images",origin,
        "fixture",MODEL,4000,"relay_image","I33");
    var ref=new ImageProvider.ReferenceImage(bytes,"image/png");
    var task=new ImageProvider.Request("云","默认","默认",1,"task:0","auto",null,null,null,null,ref);
    var result=provider((uri,ms)->fail("inline")).generate(endpoint,task);
    assertArrayEquals(bytes,result.images().getFirst().bytes());
    var post=posts.getFirst();
    assertEquals("/v1/images/edits",post.path());
    assertEquals(1,post.headers().get("Content-Type").size());
    String type=post.headers().getFirst("Content-Type");
    assertTrue(type.startsWith("multipart/form-data; boundary="));
    String text=new String(post.body(),StandardCharsets.ISO_8859_1);
    assertTrue(text.endsWith("--"+type.substring(type.indexOf('=')+1)+"--\r\n"));
    assertTrue(text.contains(new String(bytes,StandardCharsets.ISO_8859_1)));
    assertEquals(post.body().length,Integer.parseInt(post.headers().getFirst("Content-Length")));
  }

  @Test void zImageUsesTheThreeDocumentedEditPartsAndStreamsLargePngOnce() throws Exception {
    var model="完全无限制-Z-Image";
    var prompt="天空".repeat(399)+"🌅云";
    var bytes=picture(850);
    assertTrue(bytes.length>2*1024*1024);
    listen(exchange->respond(exchange,200,LINK_BODY));
    var endpoint=new ImageProvider.Endpoint("I33","primary","test","openai_images",origin,
        "fixture",model,6000,"relay_image","I33");
    var task=new ImageProvider.Request(prompt,"默认","默认",1,"task:0","auto",null,null,null,null,
        List.of(new ImageProvider.ReferenceImage(bytes,"image/png")),1,(code,id,urls)->{
          assertEquals(List.of(LINK),urls);
          actions.add("receipt");
        });
    var result=provider((uri,ms)->{actions.add("download");return picture(20);}).generate(endpoint,task);
    assertEquals(20,result.images().getFirst().width());
    assertEquals(List.of("receipt","download"),actions);
    assertEquals(1,posts.size());
    var post=posts.getFirst();
    assertEquals("/v1/images/edits",post.path());
    assertEquals("task:0",post.headers().getFirst("Idempotency-Key"));
    assertEquals(List.of(Integer.toString(post.body().length)),post.headers().get("Content-Length"));
    var contentType=post.headers().getFirst("Content-Type");
    assertTrue(contentType.startsWith("multipart/form-data; boundary="));
    String marker="--"+contentType.substring(contentType.indexOf('=')+1);
    var parts=new LinkedHashMap<String,String>();
    for (String part:new String(post.body(),StandardCharsets.ISO_8859_1).split(marker)) {
      if (part.isEmpty() || part.equals("--\r\n")) continue;
      String[] pair=part.split("\r\n\r\n",2);
      assertTrue(pair[0].startsWith("\r\nContent-Disposition: form-data; name=\""));
      assertTrue(pair[1].endsWith("\r\n"));
      assertNull(parts.put(pair[0].split("\"")[1],pair[1].substring(0,pair[1].length()-2)));
      if (pair[0].contains("filename=")) assertTrue(pair[0].endsWith("Content-Type: image/png"));
    }
    assertEquals(Set.of("model","prompt","image"),parts.keySet());
    assertArrayEquals(model.getBytes(StandardCharsets.UTF_8),parts.get("model").getBytes(StandardCharsets.ISO_8859_1));
    assertArrayEquals(prompt.getBytes(StandardCharsets.UTF_8),parts.get("prompt").getBytes(StandardCharsets.ISO_8859_1));
    assertArrayEquals(bytes,parts.get("image").getBytes(StandardCharsets.ISO_8859_1));
  }

  @Test void sapiUsesItsAdvertisedGeminiVersionWithoutChangingOtherImageRoutes() {
    String op=ImageAdapter.geminiPath("gemini-nano-banana-3");
    assertEquals("/v1beta"+op,com.dreamspace.shared.images.ImageApi.endpoint("https://sapi.nyro.lol/",op).getPath());
    assertEquals("/v1beta"+op,com.dreamspace.shared.images.ImageApi.endpoint("https://sapi.nyro.lol/v1beta",op).getPath());
    assertEquals("/v1"+op,com.dreamspace.shared.images.ImageApi.endpoint("https://images.example.com",op).getPath());
    assertEquals("/v1/images/generations",com.dreamspace.shared.images.ImageApi.endpoint("https://sapi.nyro.lol","/images/generations").getPath());
  }

  @Test void geminiKeepsTheEncodedPathApiHeaderAndBase64Parts() throws Exception {
    var bytes=picture(760);
    var model="测试 模型";
    var cap=ImageAdapter.bound("I11",model);
    var ref=new ImageProvider.ReferenceImage(bytes,"image/png");
    var task=new ImageProvider.Request("云","1:1","1K",1,"task:0","auto",null,null,null,null,ref);
    var encoded=Base64.getEncoder().encodeToString(bytes);
    listen(exchange->respond(exchange,200,"{\"candidates\":[{\"content\":{\"parts\":[{\"inlineData\":"
        +"{\"mimeType\":\"image/png\",\"data\":\""+encoded+"\"}}]}}]}"));
    var endpoint=new ImageProvider.Endpoint("I11","primary","test",cap.protocol(),origin,
        "fixture",model,5000,cap.adapter(),"I11");
    var result=provider((uri,ms)->fail("inline")).generate(endpoint,task);
    assertArrayEquals(bytes,result.images().getFirst().bytes());
    var post=posts.getFirst();
    assertEquals("/v1"+ImageAdapter.geminiPath(model),post.path());
    assertNull(post.headers().getFirst("Authorization"));
    assertEquals("fixture",post.headers().getFirst("x-goog-api-key"));
    assertEquals(encoded,json.readTree(post.body()).at("/contents/0/parts/0/inlineData/data").asText());
  }

  @Test void stalledBodyUsesOriginalDeadlineAndKeepsOnlyValidatedHeaders() throws Exception {
    listen(exchange->{
      exchange.sendResponseHeaders(200,0);
      exchange.getResponseBody().write('{');
      exchange.getResponseBody().flush();
      try { finish.await(4,TimeUnit.SECONDS); }
      catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
    });
    var failure=assertThrows(ImageTransportFailure.class,()->generate(1000,false));
    assertEquals("image_transport:read_body:timeout",failure.getMessage());
    assertEquals(200,failure.status);
    assertEquals("rid-123",failure.requestId);
    assertNull(failure.getCause());
    assertTrue(actions.isEmpty());
    assertEquals(1,posts.size());
  }
}
