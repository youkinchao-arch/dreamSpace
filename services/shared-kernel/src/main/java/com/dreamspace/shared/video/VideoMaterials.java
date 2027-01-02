package com.dreamspace.shared.video;

import java.util.*;
import java.util.regex.Pattern;

/** Optional ordered media for two exact gateway bindings. Never treat them as first or last frames. */
public record VideoMaterials(int maxImages, int maxVideos) {
  public static final int IMAGE_BYTES=10_000_000, VIDEO_BYTES=100_000_000;
  private static final Pattern MENTION=Pattern.compile("@(图片|视频)([0-9]+)");
  public static VideoMaterials of(String protocol,String model) {
    if (VideoProfile.H3.equals(protocol) && "MiniMax-H3-nsfw".equals(model)) return new VideoMaterials(9,3);
    if (VideoProfile.MUSE.equals(protocol) && "Muse Video 2.0".equals(model)) return new VideoMaterials(20,2);
    return null;
  }

  public record Item(String kind,UUID uploadId,String url) {
    @Override public String toString() { return "VideoMaterial[redacted]"; }
  }
  public record Counts(int images,int videos) {
    public int total() {return images+videos;}
  }

  public Counts validate(List<Item> items,String prompt) {
    int images=0,videos=0;
    Set<Object> seen=new HashSet<>();
    if (items.size()>maxImages+maxVideos) throw new IllegalArgumentException();
    for (var item:items) {
      if (item==null || (item.url()==null)==(item.uploadId()==null)) throw new IllegalArgumentException();
      if ("image".equals(item.kind())) images++;
      else if ("video".equals(item.kind())) videos++;
      else throw new IllegalArgumentException();
      if (item.url()!=null) VideoMaterialLink.check(item.url());
      if (!seen.add(item.url()!=null?item.url():item.uploadId())) throw new IllegalArgumentException();
    }
    if (images>maxImages || videos>maxVideos) throw new IllegalArgumentException();
    var matcher=MENTION.matcher(Objects.requireNonNullElse(prompt,""));
    while (matcher.find()) {
      String value=matcher.group(2);
      if (value.length()>2 || value.startsWith("0") ||
          Integer.parseInt(value)>("图片".equals(matcher.group(1))?images:videos))
        throw new IllegalArgumentException();
    }
    return new Counts(images,videos);
  }
}
