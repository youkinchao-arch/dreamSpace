package com.dreamspace.user.generation;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Set;

/** Bounded ISO base media container check for uploads. No external tools or network access on user nodes. */
final class Mp4Reference {
  private static final Set<String> BRANDS=Set.of("isom","iso2","iso3","iso4","iso5","iso6","iso7","iso8",
      "mp41","mp42","avc1","hvc1","M4V ","dash","MSNV");
  private final RandomAccessFile file;
  private int remaining=8192;

  private Mp4Reference(RandomAccessFile file) { this.file=file; }

  static void check(Path path) throws IOException {
    try (var file=new RandomAccessFile(path.toFile(),"r")) {
      var parser=new Mp4Reference(file);
      boolean video=false,data=false,mp4=false;
      for (long pos=0;pos<file.length();) {
        Box box=parser.box(pos,file.length());
        if (pos==0 && !box.type.equals("ftyp")) throw new IOException();
        switch (box.type) {
          case "ftyp" -> {
            if (pos!=0 || box.size()<8 || box.size()>1024 || box.size()%4!=0) throw new IOException();
            for (long offset=0;offset<box.size();offset+=4)
              if (offset!=4 && BRANDS.contains(parser.typeAt(box.start+offset))) mp4=true;
          }
          case "moov" -> video=parser.videoTrack(box);
          case "mdat" -> data|=box.size()>0;
        }
        pos=box.end;
      }
      if (!mp4 || !video || !data) throw new IOException();
    }
  }

  private record Box(String type,long start,long end) {
    long size() {return end-start;}
  }

  private String typeAt(long offset) throws IOException {
    file.seek(offset);
    byte[] bytes=new byte[4];
    file.readFully(bytes);
    return new String(bytes,StandardCharsets.US_ASCII);
  }

  private Box box(long pos,long end) throws IOException {
    if (--remaining<0 || end-pos<8) throw new IOException();
    file.seek(pos);
    long length=Integer.toUnsignedLong(file.readInt());
    String type=typeAt(pos+4);
    if (length==1) length=file.readLong();
    else if (length==0) length=end-pos;
    if (length<file.getFilePointer()-pos || length>end-pos) throw new IOException();
    return new Box(type,file.getFilePointer(),pos+length);
  }

  private boolean videoTrack(Box movie) throws IOException {
    for (long pos=movie.start;pos<movie.end;) {
      var track=box(pos,movie.end);
      if (track.type.equals("trak")) {
        for (long at=track.start;at<track.end;) {
          var media=box(at,track.end);
          if (media.type.equals("mdia") && videoMedia(media)) return true;
          at=media.end;
        }
      }
      pos=track.end;
    }
    return false;
  }

  private boolean videoMedia(Box media) throws IOException {
    boolean video=false,samples=false;
    for (long pos=media.start;pos<media.end;) {
      var child=box(pos,media.end);
      if (child.type.equals("hdlr") && child.size()>=24) video="vide".equals(typeAt(child.start+8));
      if (child.type.equals("minf")) {
        for (long at=child.start;at<child.end;) {
          var info=box(at,child.end);
          if (info.type.equals("stbl")) {
            for (long part=info.start;part<info.end;) {
              var table=box(part,info.end);
              if (table.type.equals("stsd") && table.size()>=94) {
                var entry=box(table.start+8,table.end);
                if (entry.size()>=78) {
                  file.seek(entry.start+24);
                  samples=file.readUnsignedShort()>0 && file.readUnsignedShort()>0;
                }
              }
              part=table.end;
            }
          }
          at=info.end;
        }
      }
      pos=child.end;
    }
    return video && samples;
  }
}
