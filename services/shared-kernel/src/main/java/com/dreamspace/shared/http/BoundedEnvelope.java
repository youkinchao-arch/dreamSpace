package com.dreamspace.shared.http;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.util.List;

public final class BoundedEnvelope implements HttpResponse.BodySubscriber<byte[]> {
  private final java.util.concurrent.CompletableFuture<byte[]> result=new java.util.concurrent.CompletableFuture<>();
  private final java.io.ByteArrayOutputStream body=new java.io.ByteArrayOutputStream();
  private java.util.concurrent.Flow.Subscription subscription;
  @Override public java.util.concurrent.CompletionStage<byte[]> getBody() { return result; }
  @Override public void onSubscribe(java.util.concurrent.Flow.Subscription value) { subscription=value; value.request(1); }
  @Override public void onNext(List<java.nio.ByteBuffer> buffers) {
    for (var buffer:buffers) {
      if (body.size()+buffer.remaining()>128_000) {
        subscription.cancel(); result.completeExceptionally(new IOException("HTTP response envelope too large")); return;
      }
      byte[] part=new byte[buffer.remaining()]; buffer.get(part); body.writeBytes(part);
    }
    subscription.request(1);
  }
  @Override public void onError(Throwable error) { result.completeExceptionally(error); }
  @Override public void onComplete() { result.complete(body.toByteArray()); }
}
