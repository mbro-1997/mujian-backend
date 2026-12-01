package com.mujian.backend.infrastructure.storage;

import static com.mujian.backend.common.support.D2Values.unavailable;

import com.mujian.backend.common.support.D2Codes;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.regex.Pattern;
import javax.imageio.*;
import javax.imageio.stream.ImageInputStream;

/** 一份已发布道具原件对应两个不可变展示对象，版本号同时固定编码和尺寸策略。 */
public final class PropDisplayImage {
  public static final int LARGE = 1600;
  public static final int THUMBNAIL = 360;
  private static final Pattern PROP_PHOTO = Pattern.compile("dev/d2-c/props/[0-9a-f]{32}/[0-9a-f]{32}");

  private PropDisplayImage() {}

  /** 只允许道具照片进入公开展示目录。 */
  public static String digest(String source) {
    if (!PROP_PHOTO.matcher(source).matches()) throw unavailable(D2Codes.CODE_OBJECT_STORAGE_UNAVAILABLE);
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
          .digest(source.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException(exception);
    }
  }

  /** 大小图共用版本目录，独立于所有私有材料和清理前缀。 */
  public static String directory(String digest) {
    return "public/prop-display/v1/" + digest + "/";
  }

  /** 限制解码像素数，超大图先采样再缩放。 */
  public static BufferedImage decode(byte[] bytes) {
    try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
      Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
      if (!readers.hasNext()) throw new IOException("无法识别商品图片");
      ImageReader reader = readers.next();
      try {
        reader.setInput(input, true, true);
        int width = reader.getWidth(0), height = reader.getHeight(0);
        if ((long) width * height > 20000000L) throw new IOException("商品图片超过像素上限");
        ImageReadParam param = reader.getDefaultReadParam();
        int sample = Math.max(1, Math.max(width, height) / LARGE);
        param.setSourceSubsampling(sample, sample, 0, 0);
        return reader.read(0, param);
      } finally {
        reader.dispose();
      }
    } catch (IOException exception) {
      throw unavailable(D2Codes.CODE_OBJECT_STORAGE_UNAVAILABLE, exception);
    }
  }

  /** 按原始比例生成展示副本，透明背景合成白色，只编码像素，不携带原件元数据。 */
  public static byte[] jpeg(BufferedImage source, int maxEdge) {
    double scale = Math.min(1.0, (double) maxEdge / Math.max(source.getWidth(), source.getHeight()));
    int width = Math.max(1, (int) Math.round(source.getWidth() * scale));
    int height = Math.max(1, (int) Math.round(source.getHeight() * scale));
    BufferedImage output = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
    Graphics2D graphics = output.createGraphics();
    try {
      graphics.setColor(Color.WHITE);
      graphics.fillRect(0, 0, width, height);
      graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
      graphics.drawImage(source, 0, 0, width, height, null);
    } finally {
      graphics.dispose();
    }
    try (ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
      if (!ImageIO.write(output, "jpeg", bytes)) throw new IOException("缺少 JPEG 编码器");
      return bytes.toByteArray();
    } catch (IOException exception) {
      throw unavailable(D2Codes.CODE_OBJECT_STORAGE_UNAVAILABLE, exception);
    }
  }
}
