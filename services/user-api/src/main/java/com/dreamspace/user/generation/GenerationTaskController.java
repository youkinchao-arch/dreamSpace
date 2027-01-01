package com.dreamspace.user.generation;

import com.dreamspace.user.auth.UserAuthService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/user/generation/tasks")
public class GenerationTaskController {
  private final UserAuthService auth;
  private final GenerationTaskService tasks;
  private final ImageRequestReader reader;

  public GenerationTaskController(UserAuthService auth, GenerationTaskService tasks, ImageRequestReader reader) {
    this.auth = auth;
    this.tasks = tasks;
    this.reader = reader;
  }

  @PostMapping(consumes={"application/json","application/*+json"})
  @ResponseStatus(HttpStatus.CREATED)
  public GenerationTaskService.TaskView create(
      HttpServletRequest servletRequest,
      @RequestHeader("Idempotency-Key") String idempotencyKey,
      @RequestBody byte[] request) {
    var user=session(servletRequest).userId();
    if (reader.video(request)) return tasks.createVideo(user,idempotencyKey,reader.read(request,VideoQuoteService.Create.class));
    return tasks.create(user, idempotencyKey, reader.task(request));
  }

  @GetMapping("/{taskId}")
  public GenerationTaskService.TaskView get(
      HttpServletRequest request, @PathVariable UUID taskId) {
    return tasks.require(session(request).userId(), taskId);
  }

  @GetMapping
  public List<GenerationTaskService.TaskView> list(HttpServletRequest request) {
    return tasks.list(session(request).userId());
  }

  @org.springframework.web.bind.annotation.PatchMapping("/{taskId}/privacy")
  public GenerationTaskService.TaskView privacy(HttpServletRequest request, @PathVariable UUID taskId,
      @RequestBody PrivacyRequest body) {
    return tasks.privacy(session(request).userId(),taskId,body==null?null:body.privateContent());
  }
  public record PrivacyRequest(Boolean privateContent) {}

  @DeleteMapping("/{taskId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void delete(HttpServletRequest request, @PathVariable UUID taskId) {
    tasks.recycle(session(request).userId(), taskId);
  }

  private UserAuthService.Session session(HttpServletRequest request) {
    String header = request.getHeader("Authorization");
    if (header == null || !header.startsWith("Bearer ")) throw new UserAuthService.UnauthorizedException();
    return auth.require(header.substring(7));
  }
}
