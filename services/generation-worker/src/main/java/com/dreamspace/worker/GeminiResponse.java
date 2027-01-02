package com.dreamspace.worker;

import com.dreamspace.shared.images.ImagePayloadValidator.ImageMetadata;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import static com.fasterxml.jackson.core.JsonToken.*;

/** One inline image from one candidate. A file URI is never followed. */
final class GeminiResponse {
  private GeminiResponse() {}

  static List<Gpt26Response.Item> read(ObjectMapper json, InputStream stream) throws IOException {
    byte[] image=null;
    try (var input=Gpt26Response.bounded(stream,1); var p=json.getFactory().createParser(input)) {
      p.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
      require(p.nextToken()==START_OBJECT);
      while (p.nextToken()!=END_OBJECT) {
        require(p.currentToken()==FIELD_NAME);
        String name=p.currentName();
        var token=p.nextToken();
        if ("error".equals(name)) require(token==VALUE_NULL);
        if (!"candidates".equals(name)) { p.skipChildren(); continue; }
        require(token==START_ARRAY && p.nextToken()==START_OBJECT);
        boolean hasReason=false;
        while (p.nextToken()!=END_OBJECT) {
          require(p.currentToken()==FIELD_NAME);
          name=p.currentName();
          token=p.nextToken();
          if ("finishReason".equals(name) || "finish_reason".equals(name)) {
            require(!hasReason && token==VALUE_STRING && "STOP".equals(p.getText()));
            hasReason=true;
          }
          if (!"content".equals(name)) { p.skipChildren(); continue; }
          require(token==START_OBJECT);
          while (p.nextToken()!=END_OBJECT) {
            require(p.currentToken()==FIELD_NAME);
            name=p.currentName();
            token=p.nextToken();
            if (!"parts".equals(name)) { p.skipChildren(); continue; }
            require(token==START_ARRAY);
            int parts=0;
            while (p.nextToken()!=END_ARRAY) {
              require(++parts<=64 && p.currentToken()==START_OBJECT);
              var part=part(p);
              if (part!=null) {
                require(image==null);
                image=part;
              }
            }
          }
        }
        require(p.nextToken()==END_ARRAY);
      }
      require(image!=null && p.nextToken()==null);
    }
    return List.of(new Gpt26Response.Item(null,image));
  }

  // A Gemini part may carry a signature even on a single-turn image request.
  // Never log or keep it, and never deliver an intermediate image as the final result.
  private static byte[] part(JsonParser p) throws IOException {
    byte[] image=null;
    boolean thought=false, text=false;
    while (p.nextToken()!=END_OBJECT) {
      require(p.currentToken()==FIELD_NAME);
      String name=p.currentName();
      var token=p.nextToken();
      switch (name) {
        case "thought" -> {
          require(token==VALUE_TRUE || token==VALUE_FALSE);
          thought=token==VALUE_TRUE;
        }
        case "thoughtSignature", "thought_signature" -> require(token==VALUE_STRING);
        case "text" -> {
          require(token==VALUE_STRING && image==null);
          text=true;
        }
        case "inlineData", "inline_data" -> {
          require(token==START_OBJECT && image==null && !text);
          image=inline(p);
        }
        default -> throw new IOException("Unexpected Gemini part");
      }
    }
    return thought?null:image;
  }

  private static byte[] inline(JsonParser p) throws IOException {
    String mime=null;
    byte[] bytes=null;
    while (p.nextToken()!=END_OBJECT) {
      require(p.currentToken()==FIELD_NAME);
      String key=p.currentName();
      require(p.nextToken()==VALUE_STRING);
      switch (key) {
        case "mimeType", "mime_type" -> {
          require(mime==null);
          mime=p.getText();
        }
        case "displayName", "display_name" -> { /* optional file label */ }
        case "data" -> bytes=Gpt26Response.binary(p);
        default -> throw new IOException("Unexpected inline field");
      }
    }
    require(bytes!=null && bytes.length>0);
    require((bytes[0]&255)==137 && "image/png".equals(mime)
        || (bytes[0]&255)==255 && "image/jpeg".equals(mime));
    return bytes;
  }

  static void verify(byte[] data, ImageMetadata meta, ImageProvider.Request request) throws IOException {
    if(!"自动".equals(request.aspectRatio())) {
      String[] sides=request.aspectRatio().split(":");
      long width=(long)meta.width()*Integer.parseInt(sides[1]);
      long height=(long)meta.height()*Integer.parseInt(sides[0]);
      require(Math.abs(width-height)*20<=height);
    }
    long area=(long)meta.width()*meta.height();
    require(switch (request.resolution()) {
      case "1K" -> area>=500_000 && area<2_000_000;
      case "2K" -> area>=2_000_000 && area<8_000_000;
      case "4K" -> area>=8_000_000 && area<=24_000_000;
      default -> false;
    });
    require("image/png".equals(meta.contentType()) || "image/jpeg".equals(meta.contentType()));
    StaticImageResult.verify(data,meta,meta.contentType().substring(6),meta.width()+"x"+meta.height());
  }

  private static void require(boolean valid) throws IOException {
    if (!valid) throw new IOException("Unexpected inline image result");
  }
}
