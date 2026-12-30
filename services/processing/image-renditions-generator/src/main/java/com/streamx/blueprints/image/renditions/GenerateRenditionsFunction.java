package com.streamx.blueprints.image.renditions;

import com.streamx.blueprints.cloudevents.utils.CloudEventUtils;
import com.streamx.blueprints.data.Asset;
import com.streamx.blueprints.data.Resource;
import io.cloudevents.CloudEvent;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import org.eclipse.microprofile.reactive.messaging.Acknowledgment;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.eclipse.microprofile.reactive.messaging.Outgoing;
import org.jboss.logging.Logger;

@ApplicationScoped
public class GenerateRenditionsFunction {

  @Inject
  Configuration configuration;

  @Inject
  Logger log;

  private Pattern pathPattern;
  private Map<String, Integer> widths;

  @PostConstruct
  void init() {
    pathPattern = Pattern.compile(configuration.pathPattern());
    widths = Map.copyOf(configuration.widths());
    widths.forEach((profile, width) -> {
      if (!profile.matches("[a-z0-9-]+") || width < 1 || width > 16383) {
        throw new IllegalArgumentException("Invalid rendition profile: " + profile);
      }
    });
  }

  @Incoming("incoming-assets")
  @Outgoing("rendition-assets")
  @Acknowledgment(Acknowledgment.Strategy.POST_PROCESSING)
  public Multi<CloudEvent> process(CloudEvent event) {
    return Multi.createFrom().deferred(() -> Multi.createFrom().iterable(createRenditions(event)))
        .runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
  }

  private List<CloudEvent> createRenditions(CloudEvent event) {
    String subject = CloudEventUtils.getSubject(event);
    String sourcePath = CloudEventUtils.getSubjectWithoutNamespace(subject);
    if (!pathPattern.matcher(sourcePath).matches()) {
      return List.of();
    }

    if (Asset.TYPE_UNPUBLISHED.equals(event.getType())) {
      return widths.keySet().stream()
          .map(profile -> CloudEventUtils.eventCopyWithoutData(event)
              .withSubject(renditionSubject(subject, sourcePath, profile))
              .build())
          .toList();
    }

    if (!Asset.TYPE_PUBLISHED.equals(event.getType())) {
      return List.of();
    }

    try {
      Asset asset = CloudEventUtils.getData(event, Asset.class);
      if (Resource.isEmpty(asset)) {
        return List.of();
      }
      BufferedImage source = ImageIO.read(new ByteArrayInputStream(asset.getContentAsBytes()));
      if (source == null) {
        log.warnf("Could not decode image %s", subject);
        return List.of();
      }

      List<CloudEvent> renditions = new ArrayList<>();
      widths.forEach((profile, width) -> {
        try {
          Asset rendition = new Asset(asPng(resize(source, width)), "image/png");
          renditions.add(CloudEventUtils.eventCopyWithData(event, rendition)
              .withSubject(renditionSubject(subject, sourcePath, profile))
              .build());
        } catch (IOException | RuntimeException e) {
          log.errorf(e, "Could not create rendition %s for %s", profile, subject);
        }
      });
      return renditions;
    } catch (IOException | RuntimeException e) {
      log.errorf(e, "Could not read image %s", subject);
      return List.of();
    }
  }

  private static String renditionSubject(String subject, String sourcePath, String profile) {
    String path = "/_renditions/" + profile + (sourcePath.startsWith("/") ? "" : "/")
        + sourcePath + "/image.png";
    return CloudEventUtils.getSubjectNamespace(subject)
        .map(namespace -> CloudEventUtils.createNamespacedSubject(namespace, path))
        .orElse(path);
  }

  private static BufferedImage resize(BufferedImage source, int width) {
    if (source.getWidth() <= width) {
      return source;
    }
    double scale = (double) width / source.getWidth();
    int height = Math.max(1, (int) Math.round(source.getHeight() * scale));
    BufferedImage resized = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
    Graphics2D graphics = resized.createGraphics();
    try {
      graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
          RenderingHints.VALUE_INTERPOLATION_BICUBIC);
      graphics.drawImage(source, 0, 0, width, height, null);
    } finally {
      graphics.dispose();
    }
    return resized;
  }

  private static byte[] asPng(BufferedImage image) throws IOException {
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    if (!ImageIO.write(image, "png", output)) {
      throw new IOException("PNG writer unavailable");
    }
    return output.toByteArray();
  }
}
