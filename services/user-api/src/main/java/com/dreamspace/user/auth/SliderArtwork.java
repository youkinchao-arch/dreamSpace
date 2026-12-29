package com.dreamspace.user.auth;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.random.RandomGenerator;
import javax.imageio.ImageIO;

/** Rasterize a small original landscape and its matching cutout. No remote assets or SVG markup. */
record SliderArtwork(String background, String piece) {
  static final int WIDTH = 320, HEIGHT = 164, PIECE = 52;

  static SliderArtwork render(RandomGenerator random, int x) throws IOException {
    BufferedImage scene = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
    BufferedImage cutout = new BufferedImage(PIECE, HEIGHT, BufferedImage.TYPE_INT_ARGB);
    Graphics2D g = scene.createGraphics(), tile = cutout.createGraphics();
    try {
      for (Graphics2D surface : new Graphics2D[]{g, tile}) {
        surface.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        surface.setStroke(new BasicStroke(1.6f));
      }
      landscape(g, random);
      int y = random.nextInt(12, HEIGHT - PIECE - 12);
      var shape = new Area(new RoundRectangle2D.Double(x + 2, y + 9, 40, 40, 7, 7));
      shape.add(new Area(new Ellipse2D.Double(x + 15, y + 2, 14, 14)));
      shape.add(new Area(new Ellipse2D.Double(x + 35, y + 22, 14, 14)));
      shape.subtract(new Area(new Ellipse2D.Double(x - 5, y + 22, 14, 14)));
      if (random.nextBoolean()) shape.transform(new AffineTransform(-1, 0, 0, 1, 2 * x + PIECE, 0));
      tile.translate(-x, 0);
      tile.setClip(shape);
      tile.drawImage(scene, 0, 0, null);
      tile.setClip(null);
      tile.setColor(Color.WHITE);
      tile.draw(shape);
      g.setColor(new Color(4, 22, 36, 175));
      g.fill(shape);
      g.setColor(new Color(255, 255, 255, 210));
      g.draw(shape);
    } finally {
      g.dispose();
      tile.dispose();
    }
    return new SliderArtwork(png(scene), png(cutout));
  }

  private static void landscape(Graphics2D g, RandomGenerator random) {
    boolean dusk = random.nextBoolean();
    g.setPaint(new GradientPaint(0, 0, new Color(dusk ? 0x4d578e : 0x198da8),
        0, 119, new Color(dusk ? 0xffac85 : 0xffe6b5)));
    g.fillRect(0, 0, WIDTH, HEIGHT);
    g.setColor(new Color(255, 246, 209, 222));
    g.fillOval(random.nextInt(20, 255), random.nextInt(14, 46), 41, 41);
    for (int i = 0; i < 36; i++) {
      g.setColor(new Color(255, 255, 255, random.nextInt(24, 90)));
      g.fillRoundRect(random.nextInt(WIDTH), random.nextInt(99), random.nextInt(3, 38), 2, 2, 2);
    }
    for (int layer = 0; layer < 4; layer++) {
      int level = 57 + layer * 22;
      Path2D path = new Path2D.Double();
      path.moveTo(0, HEIGHT);
      for (int i = -12; i <= WIDTH + 24; i += 12) {
        double wave = Math.sin(i * .035 + layer * 4.1) * 16 + Math.sin(i * .066 - layer) * 7;
        path.lineTo(i, level + wave + random.nextInt(-7, 8));
      }
      path.lineTo(WIDTH, HEIGHT);
      path.closePath();
      g.setPaint(new GradientPaint(0, level - 15, new Color(12, 41, 68, 90 + layer * 50),
          0, level + 30, new Color(37, dusk ? 70 : 122, 128, 80 + layer * 50)));
      g.fill(path);
    }
    for (int i = 0; i < 50; i++) {
      int x = random.nextInt(WIDTH), h = random.nextInt(8, 42), w = h / 4;
      g.setColor(new Color(6, 40, 58, random.nextInt(96, 216)));
      for (int j = 0; j < 3; j++) {
        int y = HEIGHT - h + j * h / 4;
        g.fillPolygon(new int[]{x - w, x, x + w}, new int[]{y + h / 2, y, y + h / 2}, 3);
      }
    }
  }

  private static String png(BufferedImage image) throws IOException {
    var output = new ByteArrayOutputStream();
    if (!ImageIO.write(image, "png", output)) throw new IOException("Unable to render verification");
    return Base64.getEncoder().encodeToString(output.toByteArray());
  }
}
