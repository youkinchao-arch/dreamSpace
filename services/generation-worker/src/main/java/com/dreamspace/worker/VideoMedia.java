package com.dreamspace.worker;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.dreamspace.shared.images.ImagePayloadValidator;
import com.dreamspace.shared.video.VideoProfile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/** Local inputs only. H3 compatibility runs after full source validation, never as damage repair. */
@Component
final class VideoMedia {
  static final long LIMIT=100_000_000;
  static final long WORKSPACE=300_000_000;
  private final String ffmpeg,ffprobe;
  private final Path root;
  private final ObjectMapper json;

  @org.springframework.beans.factory.annotation.Autowired
  VideoMedia(ObjectMapper json) {
    this(json,System.getenv().getOrDefault("DS_FFMPEG","ffmpeg"),System.getenv().getOrDefault("DS_FFPROBE","ffprobe"),
        Path.of(System.getProperty("java.io.tmpdir")));
  }
  VideoMedia(ObjectMapper json,String ffmpeg,String ffprobe,Path root) {
    this.json=json; this.ffmpeg=ffmpeg; this.ffprobe=ffprobe; this.root=root;
  }
  record Info(int width,int height,int durationMs,String audioCodec,String adjustment) {}
  private record Source(int width,int height,int ms,String audio,int frames,boolean quickTime,boolean resize) {}
  static final class InvalidMedia extends IOException {
    private InvalidMedia(String reason,Exception cause) {super(reason,cause);}
    private InvalidMedia(String reason) {super(reason);}
  }
  record Workspace(Path path) implements AutoCloseable {
    Path video() {return path.resolve("clip.mp4");}
    Path converted() {return path.resolve("converted.mp4");}
    Path cover() {return path.resolve("cover.jpg");}
    @Override public void close() throws IOException {
      Files.deleteIfExists(converted());
      Files.deleteIfExists(video());
      Files.deleteIfExists(cover());
      Files.deleteIfExists(path);
    }
  }
  Workspace workspace() throws IOException {
    return allocate(root,WORKSPACE);
  }

  static Workspace allocate(Path root,long requiredBytes) throws IOException {
    if (!Files.isDirectory(root) || !Files.isWritable(root) || Files.getFileStore(root).getUsableSpace()<requiredBytes)
      throw new IOException("Insufficient private video workspace");
    return new Workspace(Files.createTempDirectory(root,"dreamspace-video-").toAbsolutePath());
  }

  void probeTools() throws IOException {
    try (var ws=workspace()) {
      var decoders=run(ws,5,ffmpeg,"-hide_banner","-decoders");
      check(decoders.contains(" h264 ") && decoders.contains(" aac "));
      check(run(ws,5,ffmpeg,"-hide_banner","-encoders").contains(" mjpeg "));
      check(run(ws,5,ffprobe,"-hide_banner","-demuxers").contains("mov,mp4"));
    }
  }

  /** Check only before a new H3 submission. Other protocols and stored receipts need no H.264 encoder. */
  void probeH3Tools() throws IOException {
    try (var ws=workspace()) {
      check(run(ws,5,ffmpeg,"-hide_banner","-encoders").contains(" libx264 "));
      String filters=run(ws,5,ffmpeg,"-hide_banner","-filters");
      check(filters.contains(" scale ") && filters.contains(" pad ") && filters.contains(" setsar "));
      check(run(ws,5,ffmpeg,"-hide_banner","-muxers").contains(" mp4 "));
    }
  }

  private static String run(Workspace ws,int seconds,String... args) throws IOException {
    var builder=new ProcessBuilder(args).directory(ws.path().toFile());
    builder.environment().clear();
    builder.redirectError(ProcessBuilder.Redirect.DISCARD);
    var process=builder.start();
    try (var output=process.getInputStream()) {
      process.getOutputStream().close();
      var bytes=new java.util.concurrent.FutureTask<>(()->output.readNBytes(131073));
      Thread.startVirtualThread(bytes);
      if(!process.waitFor(seconds,TimeUnit.SECONDS) || process.exitValue()!=0) throw new IOException("Media command failed");
      var content=bytes.get(2,TimeUnit.SECONDS);
      check(content.length<=131072);
      return new String(content,StandardCharsets.UTF_8);
    } catch(InterruptedException stop) {
      Thread.currentThread().interrupt();
      throw new IOException("Media check interrupted");
    } catch(java.util.concurrent.ExecutionException|java.util.concurrent.TimeoutException failure) {
      throw new IOException("Media check failed");
    } finally {
      if (process.isAlive()) process.destroyForcibly();
    }
  }

  private static void check(boolean value) throws IOException {
    if(!value) throw new IOException("Invalid MP4 or media capability");
  }
  private static int duration(JsonNode data,int expected) throws IOException {
    double seconds=data.path("duration").asDouble(-1);
    check(Double.isFinite(seconds) && Math.abs(seconds-expected)<=0.5);
    return (int)Math.round(seconds*1000);
  }

  private Source probe(Workspace ws,String ratio,String resolution,int seconds,boolean allowH3) throws IOException {
    if (Files.size(ws.video())>LIMIT) throw new InvalidMedia("成片超过大小限制");
    boolean quickTime;
    try(var in=Files.newInputStream(ws.video())) {
      byte[] header=in.readNBytes(12);
      if (header.length!=12 || !"ftyp".equals(new String(header,4,4,StandardCharsets.US_ASCII)))
        throw new InvalidMedia("成片文件头不完整或不是可识别的视频");
      String brand=new String(header,8,4,StandardCharsets.US_ASCII);
      quickTime="qt  ".equals(brand);
      if (!(allowH3 && quickTime) && !Set.of("isom","iso2","iso4","iso5","iso6","mp41","mp42","avc1","M4V ").contains(brand))
        throw new InvalidMedia("成片封装格式不支持");
    }
    var parsed=json.readTree(run(ws,12,ffprobe,"-v","error","-max_alloc","134217728","-protocol_whitelist","file",
        "-f","mov","-enable_drefs","0","-use_absolute_path","0","-show_streams","-show_format","-of","json","clip.mp4"));
    check(parsed!=null);
    int ms=duration(parsed.path("format"),seconds);
    var streams=parsed.path("streams");
    check(streams.size()==1 || streams.size()==2);
    JsonNode video=null;
    String audio=null;
    for(var s:streams) {
      switch(s.path("codec_type").asText()) {
        case "video" -> {
          check(video==null && "h264".equals(s.path("codec_name").asText())
              && Set.of("yuv420p","yuvj420p").contains(s.path("pix_fmt").asText())
              && s.path("disposition").path("attached_pic").asInt()==0 && s.path("tags").path("rotate").asInt()==0);
          for(var side:s.path("side_data_list")) check(side.path("rotation").asInt()==0);
          check(Set.of("1:1","N/A").contains(s.path("sample_aspect_ratio").asText("1:1")));
          duration(s,seconds);
          video=s;
        }
        case "audio" -> {
          check(audio==null && "aac".equals(s.path("codec_name").asText()));
          audio="aac";
        }
        default -> throw new IOException("Unexpected MP4 track");
      }
    }
    check(video!=null);
    int w=video.path("width").asInt(),h=video.path("height").asInt();
    boolean hd="720p".equals(resolution), wide="16:9".equals(ratio);
    int longer=wide?w:h, shorter=wide?h:w;
    boolean resize=allowH3 && longer==1344 && shorter==768;
    if (!resize && (longer!=(hd?1280:1920) || shorter!=(hd?720:1080)))
      throw new InvalidMedia("成片尺寸或方向与订单不符");
    int frames=-1;
    if (!"N/A".equals(video.path("nb_frames").asText("N/A"))) {
      frames=video.path("nb_frames").asInt(0);
      check(frames>0);
    }
    return new Source(w,h,ms,audio,frames,quickTime,resize);
  }

  private int decode(Workspace ws,Source source,int seconds) throws IOException {
    String progress=run(ws,75,ffmpeg,"-nostdin","-v","error","-xerror","-max_alloc","134217728",
        "-protocol_whitelist","file","-f","mov","-enable_drefs","0","-use_absolute_path","0","-err_detect","explode",
        "-threads","2","-i","clip.mp4","-progress","pipe:1","-map","0:v:0","-map","0:a:0?","-f","null","-");
    var values=new Properties();
    values.load(new StringReader(progress));
    try {
      int frames=Integer.parseInt(values.getProperty("frame","0").trim());
      long micros=Long.parseLong(values.getProperty("out_time_us","0").trim());
      check("end".equals(values.getProperty("progress")) && frames>0
          && (source.frames()==-1 || frames==source.frames()) && Math.abs(micros/1_000_000d-seconds)<=.5);
      return frames;
    } catch(NumberFormatException e) {throw new IOException("Invalid decode progress");}
  }

  private void convert(Workspace ws,Source input) throws IOException {
    var args=new ArrayList<>(List.of(ffmpeg,"-nostdin","-v","error","-xerror","-max_alloc","134217728",
        "-protocol_whitelist","file","-f","mov","-enable_drefs","0","-use_absolute_path","0","-err_detect","explode",
        "-threads","2","-i","clip.mp4","-map","0:v:0","-map","0:a:0?","-map_metadata","-1","-map_chapters","-1"));
    if (input.resize()) {
      // Exact 7:4 source, square pixels. Preserve all of it; pad 10px on each side of the long axis.
      String filter=input.width()>input.height() ? "scale=1260:720,pad=1280:720:10:0" : "scale=720:1260,pad=720:1280:0:10";
      args.addAll(List.of("-vf",filter+",setsar=1","-c:v","libx264","-threads","2","-preset","veryfast",
          "-crf","17","-pix_fmt","yuv420p","-vsync","0"));
    } else args.addAll(List.of("-c:v","copy"));
    args.addAll(List.of("-c:a","copy","-movflags","+faststart","-fs",Long.toString(LIMIT),"-f","mp4","converted.mp4"));
    run(ws,120,args.toArray(String[]::new));
    Files.move(ws.converted(),ws.video(),StandardCopyOption.REPLACE_EXISTING);
  }

  Info inspect(Workspace ws,String protocol,String ratio,String resolution,int seconds) throws IOException {
    boolean h3=VideoProfile.H3.equals(protocol) && VideoProfile.protocol(protocol).accepts("text",ratio,resolution,seconds);
    String failure="成片媒体信息、时长或音视频轨校验失败";
    try {
      Source source=probe(ws,ratio,resolution,seconds,h3);
      failure="成片未通过完整解码校验";
      int frames=decode(ws,source,seconds);
      String adjustment=null;
      if (source.quickTime() || source.resize()) {
        failure=source.resize()?"H3 成片规格转换失败，请检查 FFmpeg 编码能力和临时空间":"H3 成片 MP4 重新封装失败";
        convert(ws,source);
        failure="H3 转换后成片复检失败";
        Source output=probe(ws,ratio,resolution,seconds,false);
        check(Objects.equals(source.audio(),output.audio()) && Math.abs(source.ms()-output.ms())<=100
            && frames==decode(ws,output,seconds));
        adjustment=source.resize()?("H3 成片 "+source.width()+"×"+source.height()+" 已等比适配为 "+output.width()+"×"+output.height())
            :"H3 成片已无损重新封装为 MP4";
        source=output;
      }
      failure="成片封面提取或校验失败";
      cover(ws);
      return new Info(source.width(),source.height(),source.ms(),source.audio(),adjustment);
    } catch (InvalidMedia known) {
      throw known;
    } catch (IOException | RuntimeException error) {
      throw new InvalidMedia(failure,error);
    }
  }

  private void cover(Workspace ws) throws IOException {
    run(ws,18,ffmpeg,"-nostdin","-v","error","-xerror","-max_alloc","134217728","-protocol_whitelist","file",
        "-f","mov","-enable_drefs","0","-use_absolute_path","0","-threads","2","-i","clip.mp4",
        "-map","0:v:0","-frames:v","1","-an","-vf","scale=640:640:force_original_aspect_ratio=decrease",
        "-threads","1","-c:v","mjpeg","-q:v","3","cover.jpg");
    check(Files.size(ws.cover())<=5_000_000);
    check("image/jpeg".equals(ImagePayloadValidator.validate(Files.readAllBytes(ws.cover())).contentType()));
  }
}
