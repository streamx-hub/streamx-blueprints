package com.streamx.blueprints.image.generator;

import com.streamx.blueprints.cloudevents.utils.CloudEventUtils;
import com.streamx.blueprints.data.Asset;
import com.streamx.blueprints.image.generator.configuration.Configuration;
import io.cloudevents.CloudEvent;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import io.smallrye.reactive.messaging.Targeted;
import io.smallrye.reactive.messaging.annotations.Outgoings;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.List;
import java.util.regex.Pattern;
import org.eclipse.microprofile.reactive.messaging.Acknowledgment;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.eclipse.microprofile.reactive.messaging.Outgoing;
import org.jboss.logging.Logger;

@ApplicationScoped
public class OptimizeImageFunction {

  private Pattern lowercasedProcessedImagePathPattern;
  private Pattern renditionPathPattern;
  private List<RenditionProfile> profiles;
  private boolean renditionsEnabled;
  private boolean forwardOriginals;
  private boolean keepOriginal;
  private LegacyImageOptimization legacy;

  @Inject
  ImageOptimizer imageOptimizer;

  @Inject
  Logger log;

  @Inject
  Configuration configuration;

  @PostConstruct
  void init() {
    lowercasedProcessedImagePathPattern =
        Pattern.compile(configuration.processedImagePathPattern().toLowerCase());
    legacy = new LegacyImageOptimization(imageOptimizer, log,
        configuration.optimizedImageFileNameSuffix());
    var renditions = configuration.renditions();
    renditionsEnabled = renditions.enabled();
    forwardOriginals = configuration.forwardOriginals().orElse(renditionsEnabled);
    if (renditionsEnabled) {
      renditionPathPattern = Pattern.compile(renditions.pathPattern());
      profiles = RenditionProfile.validate(renditions.profiles().orElseGet(List::of));
      keepOriginal = renditions.keepOriginal();
    }
  }

  @Incoming(Channels.INCOMING_ASSETS)
  @Acknowledgment(Acknowledgment.Strategy.POST_PROCESSING)
  @Outgoings({
      @Outgoing(Channels.OPTIMIZED_ASSETS),
      @Outgoing(Channels.DELIVERY_ASSETS)
  })
  public Multi<Targeted> process(CloudEvent event) {
    return Multi.createFrom().deferred(() -> Multi.createFrom().iterable(createOutputs(event)))
        .runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
  }

  private List<Targeted> createOutputs(CloudEvent event) {
    String subject = CloudEventUtils.getSubject(event);
    boolean optimizable = isOptimizable(subject);
    if (optimizable && matchesRenditions(subject)) {
      return new ImageRenditionEvents(imageOptimizer, log, profiles)
          .create(event, subject, computePathForOptimizedImage(subject), retainOriginal());
    }
    return legacy.createOutputs(event, subject, optimizable, forwardOriginals);
  }

  private boolean isOptimizable(String subject) {
    return isValidFileName(subject)
        && lowercasedProcessedImagePathPattern.matcher(subject.toLowerCase()).matches();
  }

  private boolean matchesRenditions(String subject) {
    return renditionsEnabled
        && renditionPathPattern.matcher(CloudEventUtils.getSubjectWithoutNamespace(subject))
            .matches();
  }

  private boolean retainOriginal() {
    return forwardOriginals && keepOriginal;
  }

  static boolean isAssetEvent(CloudEvent event) {
    return Asset.TYPE_PUBLISHED.equals(event.getType())
        || Asset.TYPE_UNPUBLISHED.equals(event.getType());
  }

  static boolean isValidFileName(String filePath) {
    return LegacyImageOptimization.isValidFileName(filePath);
  }

  String computePathForOptimizedImage(String filePath) {
    return legacy.computePathForOptimizedImage(filePath);
  }
}
