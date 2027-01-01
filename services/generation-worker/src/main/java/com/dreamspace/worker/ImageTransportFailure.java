package com.dreamspace.worker;

import java.io.EOFException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.ProtocolException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.util.Locale;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLException;
import org.apache.hc.core5.http.ConnectionClosedException;

/** A paid POST may already have succeeded. Only fixed, non-sensitive categories leave the transport. */
final class ImageTransportFailure extends IOException {
  enum Reason {
    RESET("连接被重置"), CLOSED("连接提前关闭"), TIMEOUT("等待超时"), TLS("安全连接失败"),
    DNS("域名解析失败"), CONNECT("连接失败"), PROTOCOL("协议异常"), NETWORK("网络异常");
    final String label;
    Reason(String label) { this.label=label; }
  }

  final Integer status;
  final String requestId;
  final Reason reason;

  ImageTransportFailure(Throwable failure, Integer status, String requestId) {
    this(classify(failure),status,requestId);
  }

  private ImageTransportFailure(Reason reason, Integer status, String requestId) {
    super("image_transport:"+(status==null?"await_headers":"read_body")+":"+reason.name().toLowerCase(Locale.ROOT));
    this.status=status;
    this.requestId=HttpImageProvider.publicRequestId(requestId);
    this.reason=reason;
  }

  String description() {
    return (status==null?"未收到上游最终响应":"收到上游 HTTP "+status+"，但未读完结果")
        +"（"+reason.label+"）。未取得可用图片或链接，请核对上游记录，避免重复生成。";
  }

  private static Reason classify(Throwable t) {
    for (int depth=0;t!=null && depth<10;depth++,t=t.getCause()) {
      if (t instanceof SocketTimeoutException || t instanceof HttpTimeoutException || t instanceof TimeoutException)
        return Reason.TIMEOUT;
      if (t instanceof UnknownHostException || t instanceof java.nio.channels.UnresolvedAddressException) return Reason.DNS;
      if (t instanceof SSLException) return Reason.TLS;
      if (t instanceof ConnectException) return Reason.CONNECT;
      if (t instanceof SocketException && t.getMessage()!=null &&
          t.getMessage().toLowerCase(Locale.ROOT).contains("reset")) return Reason.RESET;
      if (t instanceof ProtocolException || t instanceof org.apache.hc.core5.http.ProtocolException) return Reason.PROTOCOL;
      if (t instanceof EOFException || t instanceof ConnectionClosedException ||
          t instanceof java.nio.channels.ClosedChannelException) return Reason.CLOSED;
    }
    return Reason.NETWORK;
  }
}
