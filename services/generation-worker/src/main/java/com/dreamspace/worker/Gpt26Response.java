package com.dreamspace.worker;

import com.dreamspace.shared.images.GptImage2Parameters;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.InputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;

/** Decode large base64 fields directly from the HTTP stream. Never retain the JSON envelope. */
final class Gpt26Response {
  private Gpt26Response() {}
  record Item(String url,byte[] bytes) {}
  private static final int MAX_FILE=GptImage2Parameters.MAX_REFERENCE_BYTES;

  static InputStream bounded(InputStream body,int count) {
    return new FilterInputStream(body) {
      private long remaining=128_000L+count*((MAX_FILE+2L)/3)*4;
      @Override public int read() throws IOException {
        if (--remaining<0) throw new IOException();
        return super.read();
      }
      @Override public int read(byte[] b,int offset,int length) throws IOException {
        if (remaining<=0) throw new IOException();
        int n=super.read(b,offset,(int)Math.min(length,remaining));
        if (n>0) remaining-=n;
        return n;
      }
    };
  }

  static List<Item> read(ObjectMapper json,InputStream body,int count) throws IOException {
    var items=new ArrayList<Item>();
    try (var input=bounded(body,count); var parser=json.getFactory().createParser(input)) {
      parser.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
      require(parser.nextToken()==JsonToken.START_OBJECT);
      while (parser.nextToken()!=JsonToken.END_OBJECT) {
        require(parser.currentToken()==JsonToken.FIELD_NAME);
        String key=parser.currentName();
        var type=parser.nextToken();
        if ("error".equals(key)) require(type==JsonToken.VALUE_NULL);
        if (!"data".equals(key)) { parser.skipChildren(); continue; }
        require(type==JsonToken.START_ARRAY);
        while (parser.nextToken()!=JsonToken.END_ARRAY) {
          require(items.size()<count && parser.currentToken()==JsonToken.START_OBJECT);
          items.add(item(parser));
        }
      }
      require(!items.isEmpty() && parser.nextToken()==null);
      return List.copyOf(items);
    }
  }

  static byte[] binary(JsonParser parser) throws IOException {
    var target=new ByteArrayOutputStream() {
      @Override public void write(byte[] part,int off,int len) {
        if (len>MAX_FILE-size()) throw new IllegalArgumentException();
        super.write(part,off,len);
      }
      @Override public void write(int value) {
        if (size()>=MAX_FILE) throw new IllegalArgumentException();
        super.write(value);
      }
    };
    parser.readBinaryValue(target);
    return target.toByteArray();
  }

  private static Item item(JsonParser parser) throws IOException {
    String url=null;
    byte[] bytes=null;
    while (parser.nextToken()!=JsonToken.END_OBJECT) {
      require(parser.currentToken()==JsonToken.FIELD_NAME);
      String key=parser.currentName();
      var type=parser.nextToken();
      if (type==JsonToken.VALUE_NULL) continue;
      switch (key) {
        case "url" -> {
          require(type==JsonToken.VALUE_STRING);
          url=parser.getText();
          require(!url.isBlank() && url.length()<=16_384);
        }
        case "b64_json" -> {
          require(type==JsonToken.VALUE_STRING);
          bytes=binary(parser);
        }
        default -> parser.skipChildren();
      }
    }
    require((url==null)!=(bytes==null));
    return new Item(url,bytes);
  }

  // ImageIO can otherwise accept truncated PNGs and the first frame of an animation.
  static void requireStaticPng(byte[] bytes) throws IOException {
    var buffer=ByteBuffer.wrap(bytes);
    require(buffer.remaining()>=8 && buffer.getLong()==0x89504e470d0a1a0aL);
    CRC32 checksum=new CRC32();
    while (buffer.remaining()>=12) {
      int size=buffer.getInt();
      require(size>=0 && size<=buffer.remaining()-8);
      checksum.reset();
      checksum.update(bytes,buffer.position(),size+4);
      int type=buffer.getInt();
      require(type!=0x6163544c && type!=0x6663544c && type!=0x66644154); // acTL, fcTL, fdAT
      buffer.position(buffer.position()+size);
      require(buffer.getInt()==(int)checksum.getValue());
      if (type==0x49454e44) { require(size==0 && !buffer.hasRemaining()); return; }
    }
    throw new IOException();
  }

  private static void require(boolean condition) throws IOException {
    if (!condition) throw new IOException("Invalid image response");
  }
}
