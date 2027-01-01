package com.dreamspace.shared.video;

import static org.junit.jupiter.api.Assertions.*;
import com.dreamspace.shared.storage.ObjectStorage;
import java.io.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class PrivateVideoTest {
  private final Map<String,Object> row = Map.of("object_key","movie","byte_size",6,"cover_key","cover","cover_size",2);
  private final UUID asset = UUID.randomUUID();
  private final ObjectStorage storage = new ObjectStorage() {
    public boolean exists(String key) { return key.equals("movie") || key.equals("cover"); }
    public InputStream get(String key) {
      return new ByteArrayInputStream(key.equals("movie") ? new byte[]{0,1,2,3,4,5} : new byte[]{6,7});
    }
    public void put(String key,InputStream data,long length,String type) { fail(); }
    public void delete(String key) { fail(); }
  };

  @Test void singleRangesUseTheSelectedFileSizeAndDoNotLeakFollowingBytes() throws Exception {
    var range = PrivateVideo.stream(storage,row,asset,"bytes=1-2",false,false);
    assertEquals(206,range.getStatusCode().value());
    assertEquals(2,range.getHeaders().getContentLength());
    assertEquals("bytes 1-2/6",range.getHeaders().getFirst("Content-Range"));
    assertArrayEquals(new byte[]{1,2},range.getBody().getInputStream().readAllBytes());
    assertTrue(range.getHeaders().getCacheControl().contains("no-store"));
    var suffix = PrivateVideo.stream(storage,row,asset,"bytes=-1",true,false);
    assertEquals("bytes 1-1/2",suffix.getHeaders().getFirst("Content-Range"));
    assertArrayEquals(new byte[]{7},suffix.getBody().getInputStream().readAllBytes());
    var whole = PrivateVideo.stream(storage,row,asset,null,false,true);
    assertEquals(200,whole.getStatusCode().value());
    assertTrue(whole.getHeaders().getContentDisposition().isAttachment());
    for (String valid : List.of("bytes=0-","bytes=0-100","bytes=-6","bytes=-16"))
      assertEquals(new PrivateVideo.Span(0,5),PrivateVideo.parse(valid,6));
  }

  @Test void rejectsInvalidAndMultiRangesBeforeOpeningAStream() {
    for (String invalid : List.of("bytes=6-","bytes=4-3","bytes=-0","bytes=-","bytes=0-2,4-5",
        "items=0-1","bytes=-999999999999999999999999","bytes= -1")) {
      var response = PrivateVideo.stream(storage,row,asset,invalid,false,false);
      assertEquals(416,response.getStatusCode().value(),invalid);
      assertEquals("bytes */6",response.getHeaders().getFirst("Content-Range"));
      assertNull(response.getBody());
    }
  }
}
