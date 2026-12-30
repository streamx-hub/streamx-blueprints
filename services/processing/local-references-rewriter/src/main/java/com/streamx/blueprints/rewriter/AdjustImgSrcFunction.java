package com.streamx.blueprints.rewriter;

import com.streamx.blueprints.cloudevents.utils.CloudEventUtils;
import com.streamx.blueprints.data.Asset;
import com.streamx.blueprints.data.Page;
import com.streamx.blueprints.data.RenditionReference;
import com.streamx.blueprints.data.Resource;
import com.streamx.blueprints.rewriter.configuration.Configuration;
import io.cloudevents.CloudEvent;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.eclipse.microprofile.reactive.messaging.Acknowledgment;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.eclipse.microprofile.reactive.messaging.Outgoing;
import org.jboss.logging.Logger;

@ApplicationScoped
public class AdjustImgSrcFunction {

  private Pattern lowercasedProcessedPagePathPattern;

  @Inject
  Logger log;

  @Inject
  Configuration configuration;

  @Inject
  ImgSrcAdjuster imgSrcAdjuster;

  @Inject
  RenditionReferences renditionReferences;

  @PostConstruct
  void init() {
    lowercasedProcessedPagePathPattern =
        Pattern.compile(configuration.processedPagePathPattern().toLowerCase());
  }

  @Incoming(Channels.INCOMING_PAGES)
  @Outgoing(Channels.ADJUSTED_PAGES)
  @Acknowledgment(Acknowledgment.Strategy.POST_PROCESSING)
  public Multi<CloudEvent> process(CloudEvent event) {
    return Multi.createFrom().deferred(() -> Multi.createFrom().iterable(processEvent(event)))
        .runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
  }

  private List<CloudEvent> processEvent(CloudEvent event) {
    if (!configuration.renditionReferencesEnabled()) {
      return List.of(adjustPage(event));
    }
    if (isRenditionEvent(event)) {
      return renditionReferences.registerAsset(event).stream().map(this::adjustPage).toList();
    }
    if (isTrackedPage(event)) {
      return renditionReferences.registerPage(event).map(this::adjustPage).stream().toList();
    }
    return List.of(adjustPage(event));
  }

  private static boolean isRenditionEvent(CloudEvent event) {
    boolean asset = Asset.TYPE_PUBLISHED.equals(event.getType())
        || Asset.TYPE_UNPUBLISHED.equals(event.getType());
    return asset && event.getExtension(RenditionReference.PROFILE) != null;
  }

  private boolean isTrackedPage(CloudEvent event) {
    String subject = CloudEventUtils.getSubject(event);
    if (!lowercasedProcessedPagePathPattern.matcher(subject.toLowerCase()).matches()) {
      return false;
    }
    return switch (event.getType()) {
      case Page.TYPE_UNPUBLISHED -> true;
      case Page.TYPE_PUBLISHED -> !Resource.isEmpty(CloudEventUtils.getData(event, Page.class));
      default -> false;
    };
  }

  private CloudEvent adjustPage(CloudEvent event) {
    String eventType = event.getType();
    String pagePath = CloudEventUtils.getSubject(event);

    if (!Page.TYPE_PUBLISHED.equals(eventType)) {
      log.tracef("Skipping adjusting page %s - not a publish event: %s", pagePath, eventType);
      return event;
    }

    Page page = CloudEventUtils.getData(event, Page.class);
    if (Resource.isEmpty(page)) {
      log.warnf("Skipping adjusting page %s - no content", pagePath);
      return event;
    }

    if (!lowercasedProcessedPagePathPattern.matcher(pagePath.toLowerCase()).matches()) {
      log.tracef("Skipping adjusting page %s - not matching path", pagePath);
      return event;
    }

    log.tracef("Processing page %s of type %s with event time %s", pagePath, page.getType(),
        event.getTime());

    try {
      return createAdjustedPageEvent(page, pagePath, event);
    } catch (Exception e) {
      log.errorf(e, "Error adjusting content of page %s", pagePath);
      return event;
    }
  }

  private CloudEvent createAdjustedPageEvent(Page page, String pagePath, CloudEvent pageEvent) {
    String pageContent = page.getContentAsString();
    Optional<String> adjustedContent = imgSrcAdjuster.adjustPageContent(pageContent);
    if (adjustedContent.isEmpty()) {
      log.tracef("Relaying page %s with no adjustments", pagePath);
      return pageEvent;
    }

    Page adjustedPage = new Page(adjustedContent.get(), page.getType());
    log.tracef("Publishing adjusted page %s", pagePath);
    return CloudEventUtils.eventCopyWithData(pageEvent, adjustedPage).build();
  }
}
