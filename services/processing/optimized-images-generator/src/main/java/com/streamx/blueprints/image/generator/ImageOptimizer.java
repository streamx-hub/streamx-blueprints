package com.streamx.blueprints.image.generator;

import com.sksamuel.scrimage.AwtImage;
import com.sksamuel.scrimage.ImmutableImage;
import com.sksamuel.scrimage.metadata.ImageMetadata;
import com.sksamuel.scrimage.nio.ImmutableImageLoader;
import com.sksamuel.scrimage.webp.WebpWriter;
import com.streamx.blueprints.image.generator.configuration.Configuration;
import com.streamx.blueprints.image.generator.exceptions.NotAnImageException;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

@ApplicationScoped
class ImageOptimizer {

  static final String OPTIMIZED_IMAGE_EXTENSION = ".webp";

  private WebpWriter webpWriter;

  @Inject
  Configuration configuration;

  @PostConstruct
  void init() {
    webpWriter = WebpWriterFactory.createWriterInstance(configuration.webpConversion());
  }

  synchronized byte[] asWebpImage(byte[] imageBytes) throws IOException {
    return encode(prepare(imageBytes), null);
  }

  PreparedImage prepare(byte[] imageBytes) throws IOException {
    if (imageBytes == null) {
      throw new NotAnImageException("Null image bytes array");
    }
    ImmutableImageLoader imageLoader = ImmutableImage.loader().withJavaxImageReaders();
    BufferedImage image;
    try {
      image = imageLoader.fromBytes(imageBytes).awt();
    } catch (IOException ex) {
      throw new NotAnImageException("Error reading the data as an image", ex);
    }
    return new PreparedImage(image, ImageMetadata.fromBytes(imageBytes));
  }

  synchronized byte[] encode(PreparedImage source, RenditionProfile profile) throws IOException {
    BufferedImage image = source.image();
    WebpWriter writer = webpWriter;
    if (profile != null) {
      image = scaleDown(image, profile.width());
      writer = switch (profile.format()) {
        case WEBP -> WebpWriterFactory.createRenditionWriter(profile.quality());
      };
    }
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    writer.write(new AwtImage(image), source.metadata(), output);
    return output.toByteArray();
  }

  private static BufferedImage scaleDown(BufferedImage source, int maxWidth) {
    if (source.getWidth() <= maxWidth) {
      return source;
    }
    double scale = (double) maxWidth / source.getWidth();
    int height = Math.max(1, (int) Math.round(source.getHeight() * scale));
    BufferedImage resized = new BufferedImage(maxWidth, height, BufferedImage.TYPE_INT_ARGB);
    Graphics2D graphics = resized.createGraphics();
    try {
      graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
          RenderingHints.VALUE_INTERPOLATION_BICUBIC);
      graphics.drawImage(source, 0, 0, maxWidth, height, null);
    } finally {
      graphics.dispose();
    }
    return resized;
  }

  record PreparedImage(BufferedImage image, ImageMetadata metadata) {
    int width() {
      return image.getWidth();
    }
  }
}
