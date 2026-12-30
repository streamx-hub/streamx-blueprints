package com.streamx.blueprints.image.generator;

import com.streamx.blueprints.cloudevents.utils.CloudEventUtils;
import com.streamx.blueprints.data.Asset;
import com.streamx.blueprints.data.OptimizedAsset;
import com.streamx.blueprints.data.RenditionReference;
import com.streamx.blueprints.data.Resource;
import io.cloudevents.CloudEvent;
import io.cloudevents.core.builder.CloudEventBuilder;
import io.smallrye.reactive.messaging.Targeted;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.jboss.logging.Logger;

final class ImageRenditionEvents {

  private final ImageOptimizer optimizer;
  private final Logger log;
  private final List<RenditionProfile> profiles;
  private final String activeProfiles;

  ImageRenditionEvents(ImageOptimizer optimizer, Logger log, List<RenditionProfile> profiles) {
    this.optimizer = optimizer;
    this.log = log;
    this.profiles = profiles;
    this.activeProfiles = profiles.stream().map(RenditionProfile::name)
        .collect(Collectors.joining(","));
  }

  List<Targeted> create(CloudEvent event, String subject, String legacyPath, boolean keepOriginal) {
    List<Targeted> outputs = new ArrayList<>();
    if (!OptimizeImageFunction.isAssetEvent(event)) {
      return outputs;
    }
    if (keepOriginal) {
      outputs.add(Targeted.of(Channels.DELIVERY_ASSETS, event));
    }
    if (Asset.TYPE_UNPUBLISHED.equals(event.getType())) {
      unpublish(event, subject, legacyPath, outputs);
    } else {
      publish(event, subject, legacyPath, outputs);
    }
    return outputs;
  }

  private void unpublish(CloudEvent event, String subject, String legacyPath,
      List<Targeted> outputs) {
    CloudEvent legacy = CloudEventUtils.eventCopyWithoutData(event)
        .withSubject(legacyPath).withType(OptimizedAsset.TYPE_UNPUBLISHED).build();
    outputs.add(Targeted.of(Channels.OPTIMIZED_ASSETS, legacy));
    for (RenditionProfile profile : profiles) {
      CloudEvent output = renditionEvent(CloudEventUtils.eventCopyWithoutData(event),
          subject, profile).withType(Asset.TYPE_UNPUBLISHED)
          .withExtension(RenditionReference.SOURCE_UNPUBLISHED, true).build();
      outputs.add(Targeted.of(Channels.DELIVERY_ASSETS, output));
    }
  }

  private void publish(CloudEvent event, String subject, String legacyPath,
      List<Targeted> outputs) {
    Asset asset = CloudEventUtils.getData(event, Asset.class);
    if (Resource.isEmpty(asset)) {
      return;
    }
    ImageOptimizer.PreparedImage source;
    try {
      source = optimizer.prepare(asset.getContentAsBytes());
    } catch (Exception e) {
      log.warnf(e, "Cannot decode image %s", subject);
      return;
    }
    publishLegacy(event, subject, legacyPath, asset, source, outputs);
    publishProfiles(event, subject, asset, source, outputs);
  }

  private void publishLegacy(CloudEvent event, String subject, String legacyPath, Asset asset,
      ImageOptimizer.PreparedImage source, List<Targeted> outputs) {
    try {
      byte[] content = optimizer.encode(source, null);
      CloudEvent output = LegacyImageOptimization.publishOptimized(event, legacyPath,
          new OptimizedAsset(content, asset.getType(), subject));
      outputs.add(Targeted.of(Channels.OPTIMIZED_ASSETS, output));
    } catch (Exception e) {
      log.warnf(e, "Cannot encode legacy optimization for %s", subject);
    }
  }

  private void publishProfiles(CloudEvent event, String subject, Asset asset,
      ImageOptimizer.PreparedImage source, List<Targeted> outputs) {
    Map<Encoding, byte[]> encoded = new HashMap<>();
    for (RenditionProfile profile : profiles) {
      try {
        byte[] content = encode(source, profile, encoded);
        CloudEvent output = renditionEvent(
            CloudEventUtils.eventCopyWithData(event, new Asset(content, asset.getType())),
            subject, profile).withType(Asset.TYPE_PUBLISHED)
            .withExtension(RenditionReference.ACTIVE_PROFILES, activeProfiles).build();
        outputs.add(Targeted.of(Channels.DELIVERY_ASSETS, output));
      } catch (Exception e) {
        log.warnf(e, "Cannot encode image rendition %s for %s", profile.name(), subject);
      }
    }
  }

  private byte[] encode(ImageOptimizer.PreparedImage source, RenditionProfile profile,
      Map<Encoding, byte[]> encoded) throws IOException {
    Encoding key = new Encoding(Math.min(profile.width(), source.width()),
        profile.format(), profile.quality());
    byte[] content = encoded.get(key);
    if (content == null) {
      content = optimizer.encode(source, profile);
      encoded.put(key, content);
    }
    return content;
  }

  private static CloudEventBuilder renditionEvent(CloudEventBuilder builder, String subject,
      RenditionProfile profile) {
    return builder.withSubject(subject + "-" + profile.fileName())
        .withExtension(RenditionReference.SOURCE, subject)
        .withExtension(RenditionReference.PROFILE, profile.name());
  }

  private record Encoding(int width, RenditionProfile.Format format, int quality) {
  }
}
