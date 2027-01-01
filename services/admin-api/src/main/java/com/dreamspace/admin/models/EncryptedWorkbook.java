package com.dreamspace.admin.models;

import org.apache.poi.poifs.crypt.*;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.spec.SecretKeySpec;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.ZipInputStream;
import static com.dreamspace.admin.models.ModelConfigurationValidation.bad;

/** Standard Office file-open encryption. The unencrypted package is never persisted. */
final class EncryptedWorkbook {
  static final int MAX_FILE=4*1024*1024;
  private static final int MAX_XML=16*1024*1024;
  private static final int MAX_CELLS=150_000;
  private EncryptedWorkbook() {}

  static void password(String value) {
    if(value==null || value.isBlank() || value.length()<12 || value.length()>128
        || value.chars().anyMatch(Character::isISOControl)) throw bad("打开密码须为 12 至 128 个字符，不能包含控制字符");
  }

  static byte[] write(XSSFWorkbook book,String password) {
    password(password);
    try(var fs=new POIFSFileSystem(); var bytes=new ByteArrayOutputStream()) {
      var info=new EncryptionInfo(EncryptionMode.agile,CipherAlgorithm.aes256,
          HashAlgorithm.sha512,256,16,ChainingMode.cbc);
      var cipher=info.getEncryptor();
      cipher.confirmPassword(password);
      try(var encrypted=cipher.getDataStream(fs.getRoot())) { book.write(encrypted); }
      fs.writeFilesystem(bytes);
      if(bytes.size()>MAX_FILE)throw bad("模型配置过多，超出 4 MB 迁移文件上限");
      return bytes.toByteArray();
    } catch(ResponseStatusException failure) {throw failure;}
      catch(Exception failure) {throw bad("无法加密工作簿，请检查配置后重试");}
  }

  static XSSFWorkbook open(byte[] file,String password) {
    password(password);
    if(file==null || file.length<512 || file.length>MAX_FILE)throw bad("请选择 4 MB 以内的加密 Excel 文件");
    byte[] raw=null;
    try(var fs=new POIFSFileSystem(new ByteArrayInputStream(file))) {
      var info=new EncryptionInfo(fs);
      if(info.getEncryptionMode()!=EncryptionMode.agile || info.getVerifier().getSpinCount()>500000
          || info.getVerifier().getSpinCount()<10000 || info.getHeader().getHashAlgorithm()!=HashAlgorithm.sha512
          || info.getHeader().getCipherAlgorithm()!=CipherAlgorithm.aes256)throw invalid();
      var decryptor=info.getDecryptor();
      if(!decryptor.verifyPassword(password))throw invalid();
      // verifyPassword authenticates the password only. Check Office's package integrity field too.
      var mac=CryptoFunctions.getMac(info.getHeader().getHashAlgorithm());
      mac.init(new SecretKeySpec(decryptor.getIntegrityHmacKey(),mac.getAlgorithm()));
      try(var encrypted=fs.createDocumentInputStream("EncryptedPackage")) {
        byte[] ciphertext=encrypted.readNBytes(MAX_FILE+1);
        if(ciphertext.length>MAX_FILE || !MessageDigest.isEqual(mac.doFinal(ciphertext),
            decryptor.getIntegrityHmacValue()))throw invalid();
      }
      try(var stream=decryptor.getDataStream(fs)) {
        raw=stream.readNBytes(MAX_FILE+1);
        if(raw.length>MAX_FILE || raw.length!=decryptor.getLength()) throw invalid();
      }
      inspect(raw);
      return new XSSFWorkbook(new ByteArrayInputStream(raw));
    } catch(ResponseStatusException known) {throw known;}
      catch(Exception problem) {throw invalid();}
    finally {if(raw!=null)Arrays.fill(raw,(byte)0);}
  }

  private static ResponseStatusException invalid() {
    return bad("密码错误、文件损坏或不是系统导出的加密工作簿");
  }

  /** Accept only this exporter’s data tables. Bound the decompressed input before constructing
   * the workbook model, and reject active content and external relationships at the XML level. */
  private static void inspect(byte[] bytes) throws Exception {
    var xml=XMLInputFactory.newDefaultFactory();
    xml.setProperty(XMLInputFactory.SUPPORT_DTD,false);
    xml.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES,false);
    Set<String> seen=new HashSet<>();
    int remaining=MAX_XML, cells=0, elements=0;
    try(var zip=new ZipInputStream(new ByteArrayInputStream(bytes))) {
      for(var entry=zip.getNextEntry();entry!=null;entry=zip.getNextEntry()) {
        String name=entry.getName();
        if(!seen.add(name) || !name.matches("\\[Content_Types].xml|_rels/\\.rels|docProps/(app|core)\\.xml|xl/(workbook|styles|sharedStrings|theme/theme1|worksheets/sheet[1-7])\\.xml|xl/_rels/workbook\\.xml\\.rels"))
          throw bad("请使用原始导出文件，不能包含宏、外部链接或附加工作表");
        byte[] data=zip.readNBytes(remaining+1);
        remaining-=data.length;
        if(remaining<0)throw bad("工作簿展开后超过 16 MB");
        var reader=xml.createXMLStreamReader(new ByteArrayInputStream(data));
        try {
          while(reader.hasNext()) {
            int event=reader.next();
            if(event==XMLStreamConstants.DTD || event==XMLStreamConstants.ENTITY_REFERENCE)throw invalid();
            if(event!=XMLStreamConstants.START_ELEMENT)continue;
            String tag=reader.getLocalName();
            if(++elements>700_000 || tag.equals("c") && ++cells>MAX_CELLS)throw bad("工作簿内容超过上限");
            if(Set.of("f","formula","formula1","formula2","definedName","hyperlink","externalReference","oleObject","dataValidation").contains(tag)
                || tag.equals("Relationship") && "External".equalsIgnoreCase(reader.getAttributeValue(null,"TargetMode")))
              throw bad("工作簿不能包含公式、超链接或外部引用");
            if(tag.equals("Override") && Objects.toString(reader.getAttributeValue(null,"ContentType"),"").toLowerCase(Locale.ROOT).contains("macro"))
              throw bad("不可导入启用宏的工作簿");
          }
        } finally { reader.close(); Arrays.fill(data,(byte)0); }
      }
    }
  }
}
