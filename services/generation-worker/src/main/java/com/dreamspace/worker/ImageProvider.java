package com.dreamspace.worker;

import java.util.List;

public interface ImageProvider {
  Result generate(Endpoint endpoint, Request request) throws Exception;
  record Endpoint(String endpointId, String role, String providerCode, String protocol, String baseUrl,
                  String apiKey, String modelId, int timeoutMs) {}
  /** The idempotency key and immutable image settings are reused on primary/backup attempts. */
  record Request(String prompt, String aspectRatio, String resolution, int count, String idempotencyKey,
                 String size, String quality, String outputFormat, Integer outputCompression,
                 String background, ReferenceImage referenceImage) {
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
