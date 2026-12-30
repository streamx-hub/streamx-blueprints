package com.streamx.blueprints.rewriter;

import com.streamx.blueprints.cloudevents.utils.CloudEventUtils;
import com.streamx.blueprints.data.Page;
import com.streamx.blueprints.rewriter.configuration.Configuration;
import com.streamx.blueprints.state.RepositoryFactory;
import io.cloudevents.CloudEvent;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@ApplicationScoped
class RenditionReferences {

  @Inject
  Configuration configuration;

  @Inject
  RepositoryFactory repositoryFactory;

  private RenditionPageIndex pages;
  private RenditionAssetIndex assets;

  @PostConstruct
  void restore() {
    if (configuration.renditionReferencesEnabled()) {
      pages = new RenditionPageIndex(repositoryFactory.getOrCreate("rendition-pages",
          CloudEvent.class));
      assets = new RenditionAssetIndex(repositoryFactory.getOrCreate("rendition-events",
          CloudEvent.class));
    }
  }

  Optional<CloudEvent> registerPage(CloudEvent event) {
    String subject = CloudEventUtils.getSubject(event);
    if (!pages.accepts(subject, event)) {
      return Optional.empty();
    }
    return Optional.of(trackPage(subject, event));
  }

  private CloudEvent trackPage(String subject, CloudEvent event) {
    if (Page.TYPE_UNPUBLISHED.equals(event.getType())) {
      return recordWithoutDependencies(subject, event);
    }

    Page page = CloudEventUtils.getData(event, Page.class);
    if (!RenditionPage.hasReferences(page)) {
      return recordWithoutDependencies(subject, event);
    }

    RenditionPage renditionPage = RenditionPage.parse(event, page);
    Set<String> sources = renditionPage.sources();
    if (sources.isEmpty()) {
      return recordWithoutDependencies(subject, event);
    }

    pages.put(subject, event, sources);
    Page resolved = renditionPage.resolve(assets);
    return resolved == page ? event : CloudEventUtils.eventCopyWithData(event, resolved).build();
  }

  private CloudEvent recordWithoutDependencies(String subject, CloudEvent event) {
    pages.put(subject, CloudEventUtils.eventCopyWithoutData(event).build(), Set.of());
    return event;
  }

  List<CloudEvent> registerAsset(CloudEvent event) {
    return assets.register(event)
        .map(source -> pages.pagesReferencing(source).stream().map(this::refresh).toList())
        .orElseGet(List::of);
  }

  private CloudEvent refresh(CloudEvent publication) {
    Page page = CloudEventUtils.getData(publication, Page.class);
    Page resolved = RenditionPage.parse(publication, page).resolve(assets);
    return CloudEventUtils.eventCopyWithData(publication, resolved)
        .withTime(CloudEventUtils.getNow()).build();
  }
}
