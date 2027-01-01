package com.dreamspace.shared.video;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class VideoReferenceTest {
  @Test void usesDisplayOrientationAndBoundsExifToThisImageSegment() {
    var hex = HexFormat.of();
    byte[] jpeg = hex.parseHex("ffd8ffe1002245786966000049492a0008000000010012010300010000000600000000000000ffd9");
    assertTrue(VideoReference.swapped(jpeg));
    assertFalse(VideoReference.swapped(Arrays.copyOf(jpeg,26)));
    jpeg[16] = (byte)0xff;
    assertFalse(VideoReference.swapped(jpeg));
    var png = hex.parseHex("89504e470d0a1a0a0000001a655849664d4d002a0000000800010112000300000001000800000000000000000000");
    assertTrue(VideoReference.swapped(png));
    png[8] = 0x7f;
    assertFalse(VideoReference.swapped(png));
  }

  @Test void ratioToleranceIncludesBoundaryAndRespectsNarrowedCapabilities() {
    var ref = new VideoReference("first",List.of("JPEG"),10_000_000,24_000_000,List.of("16:9"));
    assertEquals("16:9",ref.ratio("image/jpeg",1584,900,10_000_000));
    for (int width : new int[]{1583,1617})
      assertThrows(IllegalArgumentException.class,()->ref.ratio("image/jpeg",width,900,10));
    assertThrows(IllegalArgumentException.class,()->ref.ratio("image/jpeg",900,1600,10));
    assertThrows(IllegalArgumentException.class,()->ref.ratio("image/jpeg",1600,900,10_000_001));
    assertThrows(IllegalArgumentException.class,()->ref.ratio("image/png",1600,900,100));
  }
}
