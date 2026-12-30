package com.streamx.blueprints.rewriter;

import com.streamx.blueprints.cloudevents.utils.CloudEventUtils;
import com.streamx.blueprints.data.Page;
import io.cloudevents.CloudEvent;
import java.util.Set;
import java.util.stream.Collectors;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

record RenditionPage(Page page, Document document, String subject) {

  private static final String SOURCE_ATTRIBUTE = "data-rendition-source";
  private static final String SELECTOR = "[" + SOURCE_ATTRIBUTE + "]";

  static boolean hasReferences(Page page) {
    return page.getContentAsString().contains(SOURCE_ATTRIBUTE);
  }

  static RenditionPage parse(CloudEvent event, Page page) {
    return new RenditionPage(page, Jsoup.parse(page.getContentAsString()), event.getSubject());
  }

  static Set<String> sources(CloudEvent event) {
    return parse(event, CloudEventUtils.getData(event, Page.class)).sources();
  }

  Set<String> sources() {
    return document.select(SELECTOR).eachAttr(SOURCE_ATTRIBUTE).stream()
        .filter(source -> source.startsWith("/") && !source.startsWith("//"))
        .map(this::sourceKey).collect(Collectors.toSet());
  }

  Page resolve(RenditionAssetIndex assets) {
    boolean adjusted = false;
    for (Element element : document.select(SELECTOR)) {
      String source = sourceKey(element.attr(SOURCE_ATTRIBUTE));
      adjusted |= resolve(element, assets, source, "data-rendition-src", "src");
      adjusted |= resolve(element, assets, source, "data-rendition-main", "data-main-src");
      adjusted |= resolve(element, assets, source, "data-rendition-lightbox", "data-lightbox-src");
    }
    return adjusted ? new Page(document.outerHtml(), page.getType()) : page;
  }

  private static boolean resolve(Element element, RenditionAssetIndex assets, String source,
      String roleAttribute, String attribute) {
    if (!element.hasAttr(roleAttribute)) {
      return false;
    }
    var path = assets.resolve(source, element.attr(roleAttribute));
    path.ifPresent(url -> element.attr(attribute, url));
    return path.isPresent();
  }

  private String sourceKey(String source) {
    int fragment = source.indexOf('#');
    String path = fragment < 0 ? source : source.substring(0, fragment);
    return CloudEventUtils.getSubjectNamespace(subject)
        .map(namespace -> CloudEventUtils.createNamespacedSubject(namespace, path))
        .orElse(path);
  }
}
