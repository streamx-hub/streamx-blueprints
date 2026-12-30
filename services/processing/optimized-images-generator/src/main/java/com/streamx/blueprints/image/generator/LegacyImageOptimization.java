package com.streamx.blueprints.image.generator;

import com.streamx.blueprints.cloudevents.utils.CloudEventUtils;
import com.streamx.blueprints.data.Asset;
import com.streamx.blueprints.data.OptimizedAsset;
import com.streamx.blueprints.data.Resource;
import io.cloudevents.CloudEvent;
import io.smallrye.reactive.messaging.Targeted;
import jakarta.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import org.apache.commons.lang3.StringUtils;
import org.jboss.logging.Logger;

final class LegacyImageOptimization {

  private final ImageOptimizer imageOptimizer;
  private final Logger log;
  private final String optimizedImageFileNameSuffixAndExtension;

  LegacyImageOptimization(ImageOptimizer imageOptimizer, Logger log, String suffix) {
    this.imageOptimizer = imageOptimizer;
    this.log = log;
    this.optimizedImageFileNameSuffixAndExtension =
        suffix + ImageOptimizer.OPTIMIZED_IMAGE_EXTENSION;
  }

  List<Targeted> createOutputs(CloudEvent event, String subject, boolean optimizable,
      boolean forwardOriginals) {
    List<Targeted> outputs = new ArrayList<>();
    if (forwardOriginals && OptimizeImageFunction.isAssetEvent(event)) {
      outputs.add(Targeted.of(Channels.DELIVERY_ASSETS, event));
    }
    CloudEvent optimized = optimizable ? createEvent(event, subject) : null;
    if (optimized != null) {
      outputs.add(Targeted.of(Channels.OPTIMIZED_ASSETS, optimized));
    }
    return outputs;
  }

  static CloudEvent publishOptimized(CloudEvent event, String path, OptimizedAsset asset) {
    return CloudEventUtils.eventCopyWithData(event, asset)
        .withSubject(path).withType(OptimizedAsset.TYPE_PUBLISHED).build();
  }

  static boolean isValidFileName(String filePath) {
    String nameWithExtension = getNameAndExtension(filePath);
    return nameWithExtension.matches(".+\\..+"); // non empty name + dot + non empty extension
  }

  private CloudEvent createEvent(CloudEvent event, String filePath) {
    String optimizedImagePath = computePathForOptimizedImage(filePath);
    String eventType = event.getType();

    if (Asset.TYPE_PUBLISHED.equals(eventType)) {
      Asset asset = CloudEventUtils.getData(event, Asset.class);
      if (Resource.isEmpty(asset)) {
        log.warnf("Skipping optimizing [%s] - no content", filePath);
        return null;
      }
      OptimizedAsset optimizedImage = createOptimizedImage(asset, filePath);
      if (optimizedImage != null) {
        log.tracef("Publishing optimized image %s", optimizedImagePath);
        return publishOptimized(event, optimizedImagePath, optimizedImage);
      }
    } else if (Asset.TYPE_UNPUBLISHED.equals(eventType)) {
      log.tracef("Unpublishing optimized image %s", optimizedImagePath);
      return CloudEventUtils.eventCopyWithoutData(event)
          .withSubject(optimizedImagePath)
          .withType(OptimizedAsset.TYPE_UNPUBLISHED)
          .build();
    } else {
      log.tracef("Skipping optimizing incoming file [%s] - unsupported event type %s", filePath,
          eventType);
    }

    return null;
  }

  @Nullable
  private OptimizedAsset createOptimizedImage(Asset originalImage, String filePath) {
    try {
      byte[] optimizedImageBytes = imageOptimizer.asWebpImage(originalImage.getContentAsBytes());
      return new OptimizedAsset(optimizedImageBytes, originalImage.getType(), filePath);
    } catch (Throwable t) {
      log.errorf(t, "Error processing file %s", filePath);
      return null;
    }
  }

  String computePathForOptimizedImage(String filePath) {
    String fileNameAndExtension = getNameAndExtension(filePath);
    String basePath = StringUtils.removeEnd(filePath, fileNameAndExtension);
    String fileName = StringUtils.substringBefore(fileNameAndExtension, '.');
    return basePath + fileName + optimizedImageFileNameSuffixAndExtension;
  }

  private static String getNameAndExtension(String filePath) {
    return filePath.contains("/")
        ? StringUtils.substringAfterLast(filePath, "/")
        : filePath.contains("\\") ? StringUtils.substringAfterLast(filePath, "\\")
            : filePath;
  }
}
