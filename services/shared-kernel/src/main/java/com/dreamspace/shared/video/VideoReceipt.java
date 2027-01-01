package com.dreamspace.shared.video;

import com.dreamspace.shared.storage.ObjectStorage;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.HexFormat;

/** Persisted before the first PUT. Contents can be restored only from these exact verified objects. */
public record VideoReceipt(String videoKey,String coverKey,long size,long coverSize,String sha256,String coverHash,
                           int width,int height,int durationMs,String audioCodec) {
  public static String hash(Path file) throws IOException {
    try (var in=Files.newInputStream(file)) {return hash(in,Files.size(file),OutputStream.nullOutputStream());}
  }

  private static String hash(InputStream in,long size,OutputStream copy) throws IOException {
    try {
      var digest=MessageDigest.getInstance("SHA-256");
      if (size<=0 || size>100_000_000) throw new IOException("Invalid object size");
      byte[] block=new byte[65536];
      for(int n;(n=in.read(block))!=-1;) {
        size-=n;
        if (size<0) throw new IOException("Unexpected object length");
        digest.update(block,0,n);
        copy.write(block,0,n);
      }
      if (size!=0) throw new IOException("Incomplete object");
      return HexFormat.of().formatHex(digest.digest());
    } catch(NoSuchAlgorithmException impossible) {throw new IllegalStateException(impossible);}
  }

  public boolean matches(ObjectStorage storage,boolean cover,OutputStream copy) throws IOException {
    String key=cover?coverKey:videoKey;
    long bytes=cover?coverSize:size;
    if (!storage.exists(key)) return false;
    try (var in=storage.open(key,0,bytes,bytes)) {
      return (cover?coverHash:sha256).equals(hash(in,bytes,copy));
    }
  }

  public boolean complete(ObjectStorage storage) throws IOException {
    return matches(storage,true,OutputStream.nullOutputStream()) && matches(storage,false,OutputStream.nullOutputStream());
  }
}
