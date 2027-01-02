package com.dreamspace.shared.video;

import java.net.InetAddress;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VideoMaterialLinkTest {
  @Test void useIndependentConfirmationOnlyForEntirelySyntheticAnswers() throws Exception {
    var real=InetAddress.getByName("1.1.1.1");
    var fake=InetAddress.getByName("198.18.0.100");
    assertTrue(VideoMaterialLink.publicHost(new InetAddress[]{real},()->fail("unexpected lookup")));
    assertTrue(VideoMaterialLink.publicHost(new InetAddress[]{fake},()->true));
    assertFalse(VideoMaterialLink.publicHost(new InetAddress[]{fake},()->false));
    for (var addr:new InetAddress[]{real,InetAddress.getByName("127.0.0.1"),InetAddress.getByName("10.1.1.1")})
      assertFalse(VideoMaterialLink.publicHost(new InetAddress[]{fake,addr},()->fail("mixed response")));
    assertEquals("cdn.example.com",VideoMaterialLink.check("https://cdn.example.com/file?sig=private"));
    assertEquals("",VideoMaterialLink.origin("http://localhost:5173"));
  }
}
