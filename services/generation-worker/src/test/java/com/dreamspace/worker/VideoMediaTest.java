package com.dreamspace.worker;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.dreamspace.shared.video.VideoProfile;
import com.dreamspace.shared.video.VideoReceipt;
import java.io.IOException;
import java.nio.file.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

class VideoMediaTest {
  @TempDir Path directory;

  @Test void insufficientSpaceAndMissingToolsLeaveNoPartialWorkspace() throws Exception {
    var missing = directory.resolve("missing-tool").toString();
    var media = new VideoMedia(new ObjectMapper(),missing,missing,directory);
    assertThrows(IOException.class,()->VideoMedia.allocate(directory,Long.MAX_VALUE));
    assertThrows(IOException.class,()->VideoMedia.allocate(directory.resolve("missing-dir"),1));
    assertThrows(IOException.class,media::probeTools);
    assertThrows(IOException.class,media::probeH3Tools);
    try (var files = Files.list(directory)) {
      assertEquals(0,files.count());
    }
  }

  @Test void concurrentWorkspacesAreIndependentAndRemoveBothOutputsOnFailure() throws Exception {
    Path first;
    try (var other = VideoMedia.allocate(directory,1)) {
      try (var ws = VideoMedia.allocate(directory,1)) {
        first = ws.path();
        assertNotEquals(first,other.path());
        Files.writeString(ws.video(),"incomplete");
        Files.writeString(ws.converted(),"interrupted");
        Files.writeString(ws.cover(),"incomplete");
      }
      assertFalse(Files.exists(first));
      assertTrue(Files.exists(other.path()));
    }
  }

  @Test
  @EnabledIfEnvironmentVariable(named="DS_FFMPEG",matches=".+")
  @EnabledIfEnvironmentVariable(named="DS_FFPROBE",matches=".+")
  void h3ValidatesOriginalAndAdaptsOnlyTheKnownContainerAndRaster() throws Exception {
    String ffmpeg=System.getenv("DS_FFMPEG");
    var media=new VideoMedia(new ObjectMapper(),ffmpeg,System.getenv("DS_FFPROBE"),directory);
    media.probeH3Tools();
    for (String size:new String[]{"1344x768","768x1344","1280x720"}) {
      boolean wide=!size.startsWith("768");
      String ratio=wide?"16:9":"9:16";
      try (var ws=media.workspace()) {
        var make=new ProcessBuilder(ffmpeg,"-nostdin","-v","error","-f","lavfi","-i","color=c=navy:s="+size+":r=2",
            "-t","20","-threads","2","-c:v","libx264","-f","mov",ws.video().toString())
            .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try {
          assertTrue(make.waitFor(30,TimeUnit.SECONDS));
          assertEquals(0,make.exitValue());
        } finally { if(make.isAlive())make.destroyForcibly(); }
        assertThrows(IOException.class,()->media.inspect(ws,VideoProfile.MUSE,ratio,"720p",20));
        assertThrows(IOException.class,()->media.inspect(ws,VideoProfile.H3,wide?"9:16":"16:9","720p",20));
        assertThrows(IOException.class,()->media.inspect(ws,VideoProfile.H3,ratio,"720p",30));
        var info=media.inspect(ws,VideoProfile.H3,ratio,"720p",20);
        assertEquals(wide?1280:720,info.width());
        assertEquals(wide?720:1280,info.height());
        assertEquals(20000,info.durationMs());
        assertNull(info.audioCodec());
        assertNotNull(info.adjustment());
        assertTrue(Files.size(ws.cover())>0);
        var hash=VideoReceipt.hash(ws.video());
        Files.delete(ws.cover());
        assertNull(media.inspect(ws,VideoProfile.H3,ratio,"720p",20).adjustment());
        assertEquals(hash,VideoReceipt.hash(ws.video()));
      }
    }
  }
}
