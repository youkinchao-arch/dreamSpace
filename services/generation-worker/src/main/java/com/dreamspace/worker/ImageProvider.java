package com.dreamspace.worker;

import java.util.List;

public interface ImageProvider {
  Result generate(Endpoint endpoint, Request request) throws Exception;
  record Endpoint(String endpointId, String role, String providerCode, String protocol, String baseUrl,
                  String apiKey, String modelId, int timeoutMs, String adapter,String template) {
    public Endpoint(String endpointId,String role,String providerCode,String protocol,String baseUrl,String apiKey,
                    String modelId,int timeoutMs,String adapter) {
      this(endpointId,role,providerCode,protocol,baseUrl,apiKey,modelId,timeoutMs,adapter,null);
    }
    boolean matchesProfile() {
      if (template==null) return com.dreamspace.shared.images.ImageAdapter.matches(adapter,protocol,modelId);
      var cap=com.dreamspace.shared.images.ImageAdapter.bound(template,modelId);
      return cap!=null && cap.adapter().equals(adapter) && cap.protocol().equals(protocol);
    }
    @Override public String toString() { return "Endpoint["+role+","+adapter+"]"; }
  }
  /** The worker records only the signed links, before the first unauthenticated GET. */
  @FunctionalInterface
  interface ReceiptSink {
    void received(int status, String requestId, List<String> locations);
  }

  /** The idempotency key and immutable image settings are reused on primary/backup attempts. */
  record Request(String prompt, String aspectRatio, String resolution, int count, String idempotencyKey,
                 String size, String quality, String outputFormat, Integer outputCompression,
                 String background, List<ReferenceImage> references, int referenceCount, ReceiptSink receipts) {
    public Request(String prompt,String aspectRatio,String resolution,int count,String idempotencyKey,
                   String size,String quality,String outputFormat,Integer outputCompression,String background,
                   List<ReferenceImage> references,int referenceCount) {
      this(prompt,aspectRatio,resolution,count,idempotencyKey,size,quality,outputFormat,outputCompression,
          background,references,referenceCount,null);
    }
    public Request {
      references=List.copyOf(references);
      if (referenceCount!=references.size()) throw new IllegalArgumentException("Incomplete reference list");
    }
    public Request(String prompt,String aspectRatio,String resolution,int count,String idempotencyKey,
                   String size,String quality,String outputFormat,Integer outputCompression,
                   String background,ReferenceImage reference) {
      this(prompt,aspectRatio,resolution,count,idempotencyKey,size,quality,outputFormat,outputCompression,background,
          reference==null?List.of():List.of(reference),reference==null?0:1);
    }
    public ReferenceImage referenceImage() { return references.isEmpty()?null:references.getFirst(); }
    public Request(String prompt, String aspectRatio, String resolution, int count, String idempotencyKey) {
      this(prompt, aspectRatio, resolution, count, idempotencyKey, legacySize(aspectRatio,resolution),
          "auto", "png", null, "opaque", null);
    }
    public Request(String prompt, String aspectRatio, String resolution, int count) {
      this(prompt, aspectRatio, resolution, count, null);
    }
    private static String legacySize(String ratio, String resolution) {
      return com.dreamspace.shared.images.GptImage2Parameters.size(
          ratio == null ? "1:1" : ratio, resolution);
    }
  }
  record ReferenceImage(byte[] bytes, String contentType) {
    int length() { return bytes.length; }
    java.net.http.HttpRequest.BodyPublisher fileBody() {
      return java.net.http.HttpRequest.BodyPublishers.ofByteArray(bytes);
    }
    java.nio.ByteBuffer content() { return java.nio.ByteBuffer.wrap(bytes).asReadOnlyBuffer(); }
    public ReferenceImage { bytes = bytes == null ? null : bytes.clone(); }
    @Override public byte[] bytes() { return bytes == null ? null : bytes.clone(); }
  }
  record Image(byte[] bytes, String contentType, int width, int height) {
    public Image(byte[] bytes, String contentType) { this(bytes,contentType,0,0); }
  }
  record Result(List<Image> images, int httpStatus, String upstreamRequestId, String retrievalDiagnostic,
                int upstreamImageCount) {
    Result(List<Image> images, int httpStatus, String upstreamRequestId) {
      this(images, httpStatus, upstreamRequestId, null, images == null ? 0 : images.size());
    }
    Result(List<Image> images, int httpStatus, String upstreamRequestId, String retrievalDiagnostic) {
      this(images, httpStatus, upstreamRequestId, retrievalDiagnostic, images == null ? 0 : images.size());
    }
    Result(List<Image> images, int httpStatus) { this(images, httpStatus, null, null); }
  }
}
