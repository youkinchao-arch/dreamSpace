package com.dreamspace.user.generation;

import com.dreamspace.user.auth.UserAuthService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/user/generation")
public class GenerationOptionsController {
  private final UserAuthService auth;
  private final GenerationOptionsService options;

  private final ImageQuoteService quotes;
  private final ImageRequestReader reader;
  private final VideoQuoteService videos;

  public GenerationOptionsController(UserAuthService auth, GenerationOptionsService options, ImageQuoteService quotes,
                                     ImageRequestReader reader,VideoQuoteService videos) {
    this.videos=videos;
    this.auth = auth;
    this.options = options;
    this.quotes = quotes;
    this.reader = reader;
  }

  @GetMapping(value="/options",params="!modelId")
  public GenerationOptionsService.GenerationOptions options(HttpServletRequest request) {
    auth.require(token(request));
    return options.getAvailableOptions();
  }

  @GetMapping("/models")
  public ResponseEntity<?> models(HttpServletRequest request,
      @RequestParam(defaultValue="image") String mediaType, @RequestParam(required=false) String q,
      @RequestParam(defaultValue="0") int offset,@RequestParam(defaultValue="20") int limit) {
    auth.require(token(request));
    if ("video".equals(mediaType)) return noCache(videos.models(q,offset,limit));
    if (!"image".equals(mediaType)) throw new GenerationTaskService.InvalidTaskException("请指定图片或视频");
    return noCache(quotes.models(q,offset,limit));
  }

  @GetMapping(value="/options",params="modelId")
  public ResponseEntity<?> selected(HttpServletRequest request,@RequestParam UUID modelId,
      @RequestParam(defaultValue="image") String mediaType) {
    auth.require(token(request));
    if ("video".equals(mediaType)) return noCache(videos.options(modelId));
    if (!"image".equals(mediaType)) throw new GenerationTaskService.InvalidTaskException("请指定图片或视频");
    return noCache(quotes.options(modelId));
  }

  @PostMapping(value="/quote",consumes={"application/json","application/*+json"})
  public ResponseEntity<?> quote(HttpServletRequest request,@RequestBody byte[] input) {
    var user=auth.require(token(request)).userId();
    if (reader.video(input)) return noCache(videos.quote(user,reader.read(input,VideoQuoteService.Input.class)));
    return noCache(quotes.quote(user,reader.quote(input)));
  }

  private static <T> ResponseEntity<T> noCache(T value) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value); }

  private String token(HttpServletRequest request) {
    String header = request.getHeader("Authorization");
    if (header == null || !header.startsWith("Bearer ")) throw new UserAuthService.UnauthorizedException();
    return header.substring(7);
  }
}
