package com.dreamspace.user.generation;

import com.dreamspace.user.auth.UserAuthService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/user/generation/reference-images")
public class GenerationReferenceImageController {
  private final UserAuthService auth;
  private final GenerationReferenceImageService references;
  public GenerationReferenceImageController(UserAuthService auth, GenerationReferenceImageService references) {
    this.auth = auth; this.references = references;
  }

  @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  @ResponseStatus(HttpStatus.CREATED)
  public GenerationReferenceImageService.UploadView upload(HttpServletRequest request, @RequestParam("file") MultipartFile file,
      @RequestParam(required=false) UUID modelId,@RequestParam(required=false) String modelVersion,
      @RequestParam(required=false) String mode) throws java.io.IOException {
    UUID userId = session(request).userId();
    if (file == null || file.isEmpty() || file.getSize() > com.dreamspace.shared.images.GptImage2Parameters.MAX_REFERENCE_BYTES)
      throw new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST,"参考图为空或文件大小超过 49 MB");
    return references.upload(userId, file.getBytes(),modelId,modelVersion,mode);
  }

  @GetMapping("/{id}")
  public ResponseEntity<InputStreamResource> get(HttpServletRequest request, @PathVariable UUID id) {
    var image = references.get(session(request).userId(), id);
    return ResponseEntity.ok().contentType(MediaType.parseMediaType(image.contentType()))
        .header(HttpHeaders.CACHE_CONTROL,"private, no-store")
        .header("X-Content-Type-Options","nosniff")
        .header(HttpHeaders.CONTENT_DISPOSITION,"inline; filename=\"reference-"+id+extension(image.contentType())+"\"")
        .body(new InputStreamResource(image.stream()));
  }

  @DeleteMapping("/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void delete(HttpServletRequest request, @PathVariable UUID id) { references.discard(session(request).userId(), id); }

  @GetMapping("/{id}/metadata")
  public ResponseEntity<GenerationReferenceImageService.ReferenceMetadata> metadata(HttpServletRequest request, @PathVariable UUID id,
      @RequestParam(defaultValue="image") String mediaType) {
    if (!"image".equals(mediaType) && !"video".equals(mediaType)) throw new GenerationTaskService.InvalidTaskException();
    return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL,"private, no-store")
        .body(references.metadata(session(request).userId(),id,"video".equals(mediaType)));
  }

  private UserAuthService.Session session(HttpServletRequest request) {
    String header=request.getHeader("Authorization");
    if(header==null||!header.startsWith("Bearer ")) throw new UserAuthService.UnauthorizedException();
    return auth.require(header.substring(7));
  }
  private static String extension(String mime) { return switch(mime) { case "image/jpeg"->".jpg"; case "image/webp"->".webp"; default->".png"; }; }
}
