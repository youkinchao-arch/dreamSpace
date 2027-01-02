package com.dreamspace.admin.models;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class EncryptedWorkbookTest {
  @Test void fileOpenPasswordIsMandatoryAndFormulaeAreNeverLoaded() throws Exception {
    String password="sample-pass-2027", text="unit-test-secret";
    try(var book=new XSSFWorkbook()) {
      var row=book.createSheet("迁移").createRow(0);
      row.createCell(0).setCellValue(text);
      var raw=new ByteArrayOutputStream();
      book.write(raw);
      assertThrows(ResponseStatusException.class,()->EncryptedWorkbook.open(raw.toByteArray(),password));
      var bytes=EncryptedWorkbook.write(book,password);
      assertFalse(new String(bytes,StandardCharsets.ISO_8859_1).contains(text));
      assertThrows(ResponseStatusException.class,()->EncryptedWorkbook.open(bytes,"wrong-password"));
      try(var actual=EncryptedWorkbook.open(bytes,password)) {
        assertEquals(text,actual.getSheetAt(0).getRow(0).getCell(0).getStringCellValue());
      }
      row.createCell(1).setCellFormula("1+1");
      var withFormula=EncryptedWorkbook.write(book,password);
      assertThrows(ResponseStatusException.class,()->EncryptedWorkbook.open(withFormula,password));
    }
  }
  @Test void typedTablesRoundTripChineseNamesSeparateCredentialsAndPrices() throws Exception {
    var x=new TransferWorkbook(new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules());
    var choice=new com.dreamspace.shared.images.ModelDraft.Choice("text",java.util.Map.of(),java.util.Map.of(),null,null);
    var p=new TransferData.Template("P1234567890abcde",1,"image",true,false,new PresetRules.Parameters(
        "I35","测试","名称",java.util.Map.of("image","中文 型号"),java.util.Map.of("resolution",java.util.List.of("1K")),java.util.List.of(choice),java.util.List.of("resolution")));
    var data=new TransferData(java.util.List.of(p),java.util.List.of(),java.util.List.of(),java.util.List.of(
        new AiTagModelAdminController.AiTagModelConfigRequest("名称","DEMO","PROVIDER","测试","中文 型号","openai_chat","https://example.invalid","sample-not-credential",10000,0,false,null)),
        new TransferData.Tariff(11,16,null,null,null,null));
    var file=x.write(data,"sample-pass-2027");
    assertEquals(data,x.read(file,"sample-pass-2027"));
    try (var book=EncryptedWorkbook.open(file,"sample-pass-2027")) {
      var version=book.getSheetAt(0).getRow(1).getCell(0);
      assertEquals("MengMo AI models / 1",version.getStringCellValue());
      version.setCellValue("DreamSpace models / 1");
      assertEquals(data,x.read(EncryptedWorkbook.write(book,"sample-pass-2027"),"sample-pass-2027"));
      version.setCellValue("MengMo AI models / 2");
      var future=EncryptedWorkbook.write(book,"sample-pass-2027");
      assertThrows(ResponseStatusException.class,()->x.read(future,"sample-pass-2027"));
    }
  }
}
