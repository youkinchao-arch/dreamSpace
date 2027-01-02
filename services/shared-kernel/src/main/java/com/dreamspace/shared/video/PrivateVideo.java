package com.dreamspace.shared.video;

import com.dreamspace.shared.storage.ObjectStorage;
import java.io.*;
import java.util.*;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.*;
import org.springframework.web.server.ResponseStatusException;

/** Auth is checked by the caller before resolving object keys or exposing the resource size. */
public final class PrivateVideo {
  private PrivateVideo() {}
  record Span(long start,long end) {long length(){return end-start+1;}}
  static Span parse(String range,long total) {
    if (range==null) return new Span(0,total-1);
    if (range.length()>48 || !range.matches("bytes=[0-9]*-[0-9]*")) return null;
    var parts=range.substring(6).split("-",2);
    try {
      if (parts[0].isEmpty()) {
        long suffix=Long.parseLong(parts[1]);
        return suffix<1?null:new Span(Math.max(0,total-suffix),total-1);
      }
      long start=Long.parseLong(parts[0]);
      long end=parts[1].isEmpty()?total-1:Math.min(total-1,Long.parseLong(parts[1]));
      return start>end?null:new Span(start,end);
    } catch(NumberFormatException invalid) {return null;}
  }

  public static ResponseEntity<InputStreamResource> stream(ObjectStorage storage,Map<String,Object> row,UUID id,
                                                           String range,boolean cover,boolean download) {
    return serve(storage,row,range,cover,download,cover?MediaType.IMAGE_JPEG:MediaType.parseMediaType("video/mp4"),
        "dream-"+id+(cover?".jpg":".mp4"),false);
  }

  public static ResponseEntity<InputStreamResource> material(ObjectStorage storage,Map<String,Object> row,String range,boolean head) {
    String mime=(String)row.get("content_type");
    String filename=switch(mime) {
      case "image/png" -> "reference.png";
      case "image/jpeg" -> "reference.jpg";
      case "video/mp4" -> "reference.mp4";
      default -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    };
    return serve(storage,row,range,false,false,MediaType.parseMediaType(mime),filename,head);
  }

  private static ResponseEntity<InputStreamResource> serve(ObjectStorage storage,Map<String,Object> row,
      String range,boolean cover,boolean download,MediaType mime,String filename,boolean head) {
    String key=(String)row.get(cover?"cover_key":"object_key");
    if (key==null || !storage.exists(key)) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"媒体文件不存在");
    long total=((Number)row.get(cover?"cover_size":"byte_size")).longValue();
    Span span=parse(range,total);
    HttpHeaders headers=new HttpHeaders();
    headers.setCacheControl("private, no-store");
    headers.set("X-Content-Type-Options","nosniff");
    headers.set(HttpHeaders.ACCEPT_RANGES,"bytes");
    if (span==null) {
      headers.set(HttpHeaders.CONTENT_RANGE,"bytes */"+total);
      return ResponseEntity.status(416).headers(headers).build();
    }
    if (range!=null) headers.set(HttpHeaders.CONTENT_RANGE,"bytes "+span.start()+"-"+span.end()+"/"+total);
    headers.setContentLength(span.length());
    headers.setContentType(mime);
    headers.setContentDisposition(ContentDisposition.builder(download?"attachment":"inline")
        .filename(filename).build());
    if (head) return ResponseEntity.status(range==null?200:206).headers(headers).build();
    try {
      var source=storage.open(key,span.start(),span.length(),total);
      var bounded=new FilterInputStream(source) {
        private long left=span.length();
        @Override public int read() throws IOException {
          if (left==0) return -1;
          int b=super.read();
          if (b!=-1) left--;
          return b;
        }
        @Override public int read(byte[] b,int off,int len) throws IOException {
          if (left==0) return -1;
          int n=super.read(b,off,(int)Math.min(left,len));
          if (n>0) left-=n;
          return n;
        }
      };
      return ResponseEntity.status(range==null?200:206).headers(headers).body(new InputStreamResource(bounded));
    } catch(IOException failure) {
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"文件暂时不能读取，请稍后重试");
    }
  }
}
