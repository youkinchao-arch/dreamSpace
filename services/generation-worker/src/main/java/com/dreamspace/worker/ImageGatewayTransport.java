package com.dreamspace.worker;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpRequest;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.async.HttpAsyncClients;
import org.apache.hc.client5.http.impl.nio.PoolingAsyncClientConnectionManagerBuilder;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.message.BasicHttpRequest;
import org.apache.hc.core5.http.nio.entity.AsyncEntityProducerWrapper;
import org.apache.hc.core5.http.nio.support.BasicRequestProducer;
import org.apache.hc.core5.http.nio.support.BasicResponseConsumer;
import org.apache.hc.core5.http.nio.support.classic.AbstractClassicEntityConsumer;
import org.apache.hc.core5.http.nio.support.classic.AbstractClassicEntityProducer;
import org.apache.hc.core5.http2.nio.command.PingCommand;
import org.apache.hc.core5.http2.nio.support.BasicPingHandler;
import org.apache.hc.core5.io.CloseMode;
import org.apache.hc.core5.reactor.Command;
import org.apache.hc.core5.reactor.IOReactorConfig;
import org.apache.hc.core5.reactor.IOSession;
import org.apache.hc.core5.reactor.IOSessionListener;
import org.apache.hc.core5.reactor.ssl.SSLIOSession;
import org.apache.hc.core5.util.Timeout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import reactor.adapter.JdkFlowAdapter;

/** One authenticated POST on a dedicated connection. PING has no HTTP request or credentials. */
final class ImageGatewayTransport implements IOSessionListener {
  private static final Logger log=LoggerFactory.getLogger(ImageGatewayTransport.class);
  private static final long PING_INTERVAL=TimeUnit.SECONDS.toNanos(5);
  private static final int BUFFER=64*1024;
  private volatile IOSession h2;
  private volatile boolean awaitingPong;
  private volatile int acknowledged;
  private volatile Headers headers;

  record Headers(int status, String requestId) {}
  record Response<T>(Headers headers, T body) {}
  @FunctionalInterface interface Reader<T> { T read(Headers headers,InputStream body) throws IOException; }

  static boolean supports(URI uri) {
    return "https".equalsIgnoreCase(uri.getScheme()) && uri.getRawUserInfo()==null
        && "sapi.nyro.lol".equalsIgnoreCase(uri.getHost())
        && (uri.getPort()==-1 || uri.getPort()==443);
  }

  <T> Response<T> send(HttpRequest request,Reader<T> reader) throws IOException,InterruptedException {
    long start=System.nanoTime();
    long deadline=start+request.timeout().orElseThrow().toNanos();
    var manager=PoolingAsyncClientConnectionManagerBuilder.create()
        .setDefaultConnectionConfig(ConnectionConfig.custom().setConnectTimeout(Timeout.ofSeconds(10)).build())
        .build();
    var client=HttpAsyncClients.custom().setConnectionManager(manager)
        .setIOSessionListener(this)
        .setIOReactorConfig(IOReactorConfig.custom().setIoThreadCount(1).build())
        .setDefaultRequestConfig(RequestConfig.custom().setAuthenticationEnabled(false).build())
        .disableAutomaticRetries().disableRedirectHandling().disableCookieManagement().disableAuthCaching()
        .addRequestInterceptorLast((message,entity,context)->{
          // H2 does not require a length, but the image gateway accepts the same known length as H1.
          if (entity!=null && entity.getContentLength()>=0 && !message.containsHeader("Content-Length")
              && !message.containsHeader("Transfer-Encoding"))
            message.setHeader("Content-Length",Long.toString(entity.getContentLength()));
        })
        .addResponseInterceptorFirst((response,entity,context)->{
          if (response.getCode()>=200) {
            String id=HttpImageProvider.requestId(name -> {
              var header=response.getFirstHeader(name);
              return header==null || header.getValue()==null?"":header.getValue();
            });
            headers=new Headers(response.getCode(),HttpImageProvider.publicRequestId(id));
          }
        }).build();
    var streams=Executors.newVirtualThreadPerTaskExecutor();
    try {
      var producer=producer(request,streams);
      var consumer=new BasicResponseConsumer<>(new AbstractClassicEntityConsumer<T>(BUFFER,streams) {
        @Override protected T consumeData(ContentType ignored,InputStream input) throws IOException {
          // Jackson closes its input on errors. Do not let close() drain an oversized or stalled body.
          return reader.read(headers,new FilterInputStream(input) {
            @Override public void close() { }
          });
        }
      });
      client.start();
      var pending=client.execute(producer,consumer,null);
      try {
        var result=await(pending,deadline);
        if (headers==null) throw new ImageTransportFailure(new java.io.EOFException(),null,null);
        T body=result.getBody();
        if (body==null) body=reader.read(headers,InputStream.nullInputStream());
        return new Response<>(headers,body);
      } catch (ExecutionException | TimeoutException | CancellationException failure) {
        if (failure.getCause() instanceof HttpImageProvider.ProviderException rejected) throw rejected;
        if (failure.getCause() instanceof HttpImageProvider.ResultRetrievalException invalid) throw invalid;
        Headers received=headers;
        throw new ImageTransportFailure(failure,received==null?null:received.status(),
            received==null?null:received.requestId());
      } finally { pending.cancel(true); }
    } finally {
      client.close(CloseMode.IMMEDIATE);
      streams.shutdownNow();
      log.info("Image gateway: protocol={}, elapsed_ms={}, status={}, ping_acks={}",
          h2!=null?"h2":"other",TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start),
          headers==null?null:headers.status(),acknowledged);
    }
  }

  // A timer tick only checks the original future. It never renews the overall deadline or posts again.
  private <T> T await(Future<T> pending,long deadline)
      throws InterruptedException,ExecutionException,TimeoutException {
    while (true) {
      long remaining=deadline-System.nanoTime();
      if (remaining<=0) throw new TimeoutException();
      try { return pending.get(Math.min(remaining,PING_INTERVAL),TimeUnit.NANOSECONDS); }
      catch (TimeoutException tick) {
        if (System.nanoTime()>=deadline) throw tick;
        if (!pending.isDone()) keepAlive();
      }
    }
  }

  void keepAlive() {
    var session=h2;
    if (session==null || !session.isOpen() || awaitingPong) return;
    awaitingPong=true;
    session.enqueue(new PingCommand(new BasicPingHandler(ok -> {
      if (Boolean.TRUE.equals(ok)) acknowledged++;
      awaitingPong=false;
    })),Command.Priority.IMMEDIATE);
  }

  private static BasicRequestProducer producer(HttpRequest request,Executor streams) {
    var wire=new BasicHttpRequest(request.method(),request.uri());
    request.headers().map().forEach((key,values)->values.forEach(value->wire.addHeader(key,value)));
    var body=request.bodyPublisher().orElseThrow();
    var type=ContentType.parse(request.headers().firstValue("Content-Type").orElseThrow());
    var entity=new AbstractClassicEntityProducer(BUFFER,type,streams) {
      @Override protected void produceData(ContentType ignored,OutputStream output) throws IOException {
        // Reuse the original multipart / JSON publisher with bounded demand, including inline references.
        var chunks=JdkFlowAdapter.flowPublisherToFlux(body).map(DefaultDataBufferFactory.sharedInstance::wrap);
        try (var input=DataBufferUtils.subscriberInputStream(chunks,2)) {
          input.transferTo(output);
        }
      }
    };
    return new BasicRequestProducer(wire,new AsyncEntityProducerWrapper(entity) {
      @Override public long getContentLength() { return body.contentLength(); }
      @Override public boolean isChunked() { return body.contentLength()<0; }
      @Override public boolean isRepeatable() { return false; }
    });
  }

  @Override public void connected(IOSession session) {
    if (session instanceof SSLIOSession tls && tls.getTlsDetails()!=null
        && "h2".equals(tls.getTlsDetails().getApplicationProtocol())) h2=session;
  }
  @Override public void startTls(IOSession session) { }
  @Override public void inputReady(IOSession session) { }
  @Override public void outputReady(IOSession session) { }
  @Override public void disconnected(IOSession session) { }
  @Override public void exception(IOSession session,Exception failure) { }
  @Override public void timeout(IOSession session) { }
}
