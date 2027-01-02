package com.dreamspace.user.generation;

import com.dreamspace.shared.storage.ObjectStorage;
import com.dreamspace.shared.video.PrivateVideo;
import com.dreamspace.user.auth.UserAuthService;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/user/generation/video-materials")
final class VideoMaterialController {
  private final UserAuthService auth;
  private final VideoQuoteService videos;
  private final VideoMaterialFiles files;
  private final ObjectStorage storage;
  private final ImageQuoteService rate;

  VideoMaterialController(UserAuthService auth,VideoQuoteService videos,VideoMaterialFiles files,
                          ObjectStorage storage,ImageQuoteService rate) {
    this.auth=auth; this.videos=videos; this.files=files; this.storage=storage; this.rate=rate;
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  VideoMaterialFiles.Upload upload(HttpServletRequest request,@RequestParam UUID modelId,
                                   @RequestParam String modelVersion) throws IOException {
    var owner=user(request);
    if (rate.rate(owner)>150) throw new GenerationTaskService.RateLimitExceededException(60);
    videos.requireMediaUpload(modelId,modelVersion);
    return files.upload(owner,request.getContentType(),request.getContentLengthLong(),request.getInputStream());
  }

  @DeleteMapping("/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void discard(HttpServletRequest request,@PathVariable UUID id) {
    files.discard(user(request),id);
  }

  @GetMapping("/access/{token}")
  ResponseEntity<InputStreamResource> access(HttpServletRequest request,@PathVariable String token) {
    var row=files.resolve(token);
    if (row==null) return missing();
    try {
      return PrivateVideo.material(storage,row,request.getHeader("Range"),"HEAD".equals(request.getMethod()));
    } catch (ResponseStatusException | IllegalStateException unavailable) { return missing(); }
  }

  private static ResponseEntity<InputStreamResource> missing() {
    return ResponseEntity.status(404).cacheControl(CacheControl.noStore()).build();
  }

  private UUID user(HttpServletRequest request) {
    String header=request.getHeader("Authorization");
    if (header==null || !header.startsWith("Bearer ")) throw new UserAuthService.UnauthorizedException();
    return auth.require(header.substring(7)).userId();
  }
}
