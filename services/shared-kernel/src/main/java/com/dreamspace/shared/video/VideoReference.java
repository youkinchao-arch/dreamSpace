package com.dreamspace.shared.video;

import com.dreamspace.shared.images.GptImage2Parameters;
import com.dreamspace.shared.images.ImagePayloadValidator;
import com.dreamspace.shared.images.ModelDraft.Choice;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

/** All limits and ratios are evaluated in display orientation. Media is never cropped. */
public record VideoReference(String role,List<String> formats,int maxBytes,long maxPixels,List<String> ratios) {
  public static VideoReference of(Choice choice) {
    String role=VideoProfile.role(choice.id());
    if (role==null) return null;
    var input=choice.inputs().get(role);
    int mb=Math.min(10,Math.min(input.fileMb(),choice.totalMb()==null?10:choice.totalMb()));
    return new VideoReference(role,input.formats(),mb*1_000_000,GptImage2Parameters.MAX_REFERENCE_PIXELS,choice.fields().get("ratio"));
  }

  public String ratio(String mime,int width,int height,long size) {
    if (size<=0 || size>maxBytes || width<1 || height<1 || (long) width*height>maxPixels ||
        !formats.contains(switch(mime){case "image/png"->"PNG";case "image/jpeg"->"JPEG";default->"";}))
      throw new IllegalArgumentException("请使用符合所选模型大小和格式限制的 PNG 或 JPEG 图片");
    String ratio=width>height?"16:9":"9:16";
    long expected=height*(width>height?16L:9L);
    if (!ratios.contains(ratio) || Math.abs(width*(width>height?9L:16L)-expected)*100>expected)
      throw new IllegalArgumentException("图片画幅应为 "+String.join(" 或 ",ratios)+"（允许 1% 误差），请更换图片");
    return ratio;
  }

  public ImagePayloadValidator.ImageMetadata oriented(byte[] bytes) {
    var info=ImagePayloadValidator.validate(bytes);
    boolean swap=swapped(bytes);
    int w=swap?info.height():info.width(), h=swap?info.width():info.height();
    ratio(info.contentType(),w,h,info.byteSize());
    return new ImagePayloadValidator.ImageMetadata(info.contentType(),w,h,info.byteSize());
  }

  // Only read IFD0 orientation (short tag 0x112). Never follow linked directories or embedded data.
  public static boolean swapped(byte[] bytes) {
    if (bytes.length<12) return false;
    var b=ByteBuffer.wrap(bytes);
    if (b.getShort(0)==(short)0xffd8) {
      int i=2;
      while (i+4<=bytes.length && bytes[i]==(byte)255) {
        int marker=Byte.toUnsignedInt(bytes[i+1]);
        if (marker==255) { i++; continue; }
        if (marker==0xda || marker==0xd9) break;
        int n=Short.toUnsignedInt(b.getShort(i+2));
        if (n<2 || n>bytes.length-i-2) break;
        if (marker==0xe1 && n>=16 && b.getInt(i+4)==0x45786966 && b.getShort(i+8)==0)
          return tiff(b.slice(i+10,n-8));
        i+=2+n;
      }
    } else if (b.getInt(0)==0x89504e47) {
      for (int i=8;i+12<=bytes.length;) {
        int n=b.getInt(i);
        if (n<0 || n>bytes.length-i-12) break;
        if (b.getInt(i+4)==0x65584966) return tiff(b.slice(i+8,n));
        i+=12+n;
      }
    }
    return false;
  }

  private static boolean tiff(ByteBuffer b) {
    if (b.limit()<10) return false;
    if (b.getShort(0)==0x4949) b.order(ByteOrder.LITTLE_ENDIAN);
    else if (b.getShort(0)!=0x4d4d) return false;
    int offset=b.getInt(4);
    if (b.getShort(2)!=42 || offset<8 || offset>b.limit()-2) return false;
    int count=Short.toUnsignedInt(b.getShort(offset));
    for (int i=offset+2;count-->0 && i<=b.limit()-12;i+=12)
      if (b.getShort(i)==0x112 && b.getShort(i+2)==3 && b.getInt(i+4)==1)
        return b.getShort(i+8)>=5 && b.getShort(i+8)<=8;
    return false;
  }
}
