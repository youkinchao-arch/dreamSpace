package com.dreamspace.admin.models;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.Semaphore;
import static com.dreamspace.admin.models.ModelConfigurationValidation.bad;

@RestController
@RequestMapping("/api/admin/models/transfer")
public class ModelTransferController {
  @Order(Ordered.HIGHEST_PRECEDENCE)
  @RestControllerAdvice(assignableTypes=ModelTransferController.class)
  static class Errors extends ModelAdminErrorHandler {}

  private static final String RIGHTS="dreamspace.admin.permissions", ACTOR="dreamspace.admin.employeeNo";
  private static final Set<String> REQUIRED=Set.of("models.transfer","models.read","models.write",
      "system_settings.read","system_settings.write");
  private static final int MAX_INPUT=6*1024*1024;
  private final Semaphore gate=new Semaphore(1);
  private final ModelTransferService service;
  private final TransferWorkbook workbook;
  private final ObjectMapper json;

  ModelTransferController(ModelTransferService service,TransferWorkbook workbook,ObjectMapper json){
    this.service=service;
    this.workbook=workbook;
    this.json=json.copy().enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
        com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
  }

  record Request(UUID requestId,String password,byte[] file,UUID previewId) {
    @Override public String toString(){return "Transfer [protected]";}
  }

  @PostMapping(value="/{action:export|preview|import}",consumes=MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<?> transfer(@PathVariable String action,@RequestAttribute(RIGHTS) Set<String> permissions,
      @RequestAttribute(ACTOR) String actor,HttpServletRequest http) {
    if(!permissions.containsAll(REQUIRED))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"没有完整模型迁移权限");
    if(!gate.tryAcquire())throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"另有迁移正在处理，请稍后重试");
    byte[] bytes=null;
    try {
      bytes=http.getInputStream().readNBytes(MAX_INPUT+1);
      if(bytes.length>MAX_INPUT)throw bad("请选择 4 MB 以内的加密工作簿");
      var input=json.readValue(bytes,Request.class);
      if(input==null || input.requestId()==null)throw bad("缺少迁移请求标识");
      EncryptedWorkbook.password(input.password());
      var response=ResponseEntity.ok().cacheControl(CacheControl.noStore());
      if(action.equals("export")) {
        var data=service.snapshot();
        byte[] file=workbook.write(data,input.password());
        service.audit(actor,action,input.requestId(),digest(file),Map.of("models",data.models().size(),
            "presets",data.templates().size(),"legacy",data.legacy().size(),"tags",data.tags().size()));
        return response.contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
            .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\"dreamspace-models.xlsx\"").body(file);
      }
      var data=workbook.read(input.file(),input.password());
      var hash=digest(input.file());
      if(action.equals("preview"))return response.body(service.preview(data,hash,actor));
      return response.body(service.apply(data,hash,actor,input.requestId(),input.previewId()));
    } catch(ResponseStatusException expected) {throw expected;}
      catch(Exception problem) {throw bad("模型迁移未完成。请核对文件格式、数据冲突和站点加密配置，配置未部分写入");}
    finally {
      if(bytes!=null)Arrays.fill(bytes,(byte)0);
      gate.release();
    }
  }
  private static String digest(byte[] file) throws Exception {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file));
  }
}
