package com.dreamspace.worker;

import com.dreamspace.shared.images.ImagePayloadValidator.ImageMetadata;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** An image decoder alone can accept an incomplete stream or only the first frame. */
final class StaticImageResult {
  private StaticImageResult() {}

  static void verify(byte[] data, ImageMetadata meta, String format, String size) throws IOException {
    require(meta.contentType().equals("image/"+format));
    require("auto".equals(size) || size.equals(meta.width()+"x"+meta.height()));
    verifyStatic(data,meta);
  }

  static void verifyStatic(byte[] data,ImageMetadata meta) throws IOException {
    switch (meta.contentType()) {
      case "image/png" -> Gpt26Response.requireStaticPng(data);
      case "image/jpeg" -> singleJpeg(data);
      case "image/webp" -> singleWebp(data);
      default -> throw new IOException("Unsupported output");
    }
  }

  private static void singleJpeg(byte[] data) throws IOException {
    var in=ByteBuffer.wrap(data);
    require(in.remaining()>=4 && in.getShort()==(short)0xffd8);
    boolean entropy=false,seenScan=false;
    while (in.hasRemaining()) {
      int code=in.get()&255;
      if (code!=255) { require(entropy); continue; }
      do {
        require(in.hasRemaining());
        code=in.get()&255;
      } while (code==255);
      if (code==0 || (code>=0xd0 && code<=0xd7)) { require(entropy); continue; }
      if (code==0xd9) { require(seenScan && !in.hasRemaining()); return; }
      require(code!=0xd8 && in.remaining()>=2);
      int length=(in.getShort()&0xffff)-2;
      require(length>=0 && length<=in.remaining());
      in.position(in.position()+length);
      entropy=code==0xda;
      seenScan|=entropy;
    }
    throw new IOException("Missing JPEG end");
  }

  private static void singleWebp(byte[] data) throws IOException {
    var in=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
    require(in.remaining()>=12 && in.getInt()==0x46464952 && in.getInt()==data.length-8
        && in.getInt()==0x50424557); // RIFF, WEBP
    boolean seen=false;
    while (in.hasRemaining()) {
      require(in.remaining()>=8);
      int type=in.getInt(),length=in.getInt();
      require(length>=0 && length+(length&1L)<=in.remaining());
      switch (type) {
        case 0x4d494e41,0x464d4e41 -> throw new IOException("Animated WebP"); // ANIM, ANMF
        case 0x58385056 -> require(length==10 && (in.get(in.position())&2)==0); // VP8X
        case 0x20385056,0x4c385056 -> { require(!seen && length>0); seen=true; } // VP8, VP8L
      }
      in.position(in.position()+length+(length&1));
    }
    require(seen);
  }

  private static void require(boolean condition) throws IOException {
    if (!condition) throw new IOException("Invalid static image result");
  }
}
