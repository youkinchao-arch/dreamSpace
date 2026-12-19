package com.dreamspace.shared.images;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/** Content-sniffing image validation shared by authenticated uploads and upstream results. */
public final class ImagePayloadValidator {
  static { ImageIO.scanForPlugins(); }
  private ImagePayloadValidator() {}

  public static ImageMetadata validate(byte[] bytes) {
    if (bytes == null || bytes.length == 0 || bytes.length > GptImage2Parameters.MAX_REFERENCE_BYTES)
      throw new InvalidImageException("图片为空或文件大小超出限制");
    String mime = sniff(bytes);
    if (!GptImage2Parameters.supportedReferenceMime(mime)) throw new InvalidImageException("图片格式不受支持");
    try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
      if (input == null) throw new InvalidImageException("图片无法读取");
      Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
      if (!readers.hasNext()) throw new InvalidImageException("图片无法解码");
      ImageReader reader = readers.next();
      try {
        reader.setInput(input, true, true);
        int width = reader.getWidth(0);
        int height = reader.getHeight(0);
        long pixels = (long) width * height;
        if (width < 1 || height < 1 || pixels > GptImage2Parameters.MAX_REFERENCE_PIXELS)
          throw new InvalidImageException("图片像素尺寸超出限制");
        BufferedImage decoded = reader.read(0);
        if (decoded == null || decoded.getWidth() != width || decoded.getHeight() != height)
          throw new InvalidImageException("图片内容损坏或无法解码");
        decoded.flush();
        return new ImageMetadata(mime, width, height, bytes.length);
      } finally { reader.dispose(); }
    } catch (IOException | RuntimeException failure) {
      if (failure instanceof InvalidImageException invalid) throw invalid;
      throw new InvalidImageException("图片内容损坏或无法解码", failure);
    }
  }

  private static String sniff(byte[] bytes) {
    if (bytes.length >= 8 && (bytes[0] & 0xff) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N'
        && bytes[3] == 'G' && bytes[4] == 0x0d && bytes[5] == 0x0a && bytes[6] == 0x1a && bytes[7] == 0x0a)
      return "image/png";
    if (bytes.length >= 3 && (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xd8 && (bytes[2] & 0xff) == 0xff)
      return "image/jpeg";
    if (bytes.length >= 12 && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
        && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P') return "image/webp";
    return "application/octet-stream";
  }

  public record ImageMetadata(String contentType, int width, int height, long byteSize) {}
  public static final class InvalidImageException extends RuntimeException {
    public InvalidImageException(String message) { super(message); }
    public InvalidImageException(String message, Throwable cause) { super(message, cause); }
  }
}
