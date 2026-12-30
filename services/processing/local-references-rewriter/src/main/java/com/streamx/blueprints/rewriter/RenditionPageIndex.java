package com.streamx.blueprints.rewriter;

import com.streamx.blueprints.data.Page;
import com.streamx.blueprints.state.StateRepository;
import io.cloudevents.CloudEvent;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class RenditionPageIndex {

  private final StateRepository<CloudEvent> pages;
  private final Map<String, Set<String>> sourcesByPage = new HashMap<>();
  private final Map<String, Set<String>> pagesBySource = new HashMap<>();

  RenditionPageIndex(StateRepository<CloudEvent> pages) {
    this.pages = pages;
    try (var storedPages = pages.entries()) {
      storedPages.filter(entry -> entry.getValue().getData() != null)
          .forEach(entry -> add(entry.getKey(), RenditionPage.sources(entry.getValue())));
    }
  }

  void put(String subject, CloudEvent event, Set<String> sources) {
    pages.put(subject, event);
    removeDependencies(subject);
    add(subject, sources);
  }

  boolean accepts(String subject, CloudEvent event) {
    return RenditionEventOrder.accepts(event, pages.get(subject), Page.TYPE_UNPUBLISHED);
  }

  List<CloudEvent> pagesReferencing(String source) {
    return pagesBySource.getOrDefault(source, Set.of()).stream().map(pages::get).toList();
  }

  private void add(String subject, Set<String> sources) {
    if (!sources.isEmpty()) {
      sourcesByPage.put(subject, sources);
      sources.forEach(source -> pagesBySource.computeIfAbsent(source, key -> new HashSet<>())
          .add(subject));
    }
  }

  private void removeDependencies(String subject) {
    Set<String> previous = sourcesByPage.remove(subject);
    if (previous == null) {
      return;
    }
    for (String source : previous) {
      Set<String> dependents = pagesBySource.get(source);
      dependents.remove(subject);
      if (dependents.isEmpty()) {
        pagesBySource.remove(source);
      }
    }
  }
}
