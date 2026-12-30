package com.streamx.blueprints.rewriter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.streamx.blueprints.cloudevents.utils.CloudEventUtils;
import com.streamx.blueprints.data.Asset;
import com.streamx.blueprints.data.Page;
import com.streamx.blueprints.data.RenditionReference;
import io.cloudevents.CloudEvent;
import io.cloudevents.core.builder.CloudEventBuilder;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.smallrye.reactive.messaging.memory.InMemoryConnector;
import io.smallrye.reactive.messaging.memory.InMemorySink;
import io.smallrye.reactive.messaging.memory.InMemorySource;
import jakarta.enterprise.inject.Any;
import jakarta.inject.Inject;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Map;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@QuarkusTest
@TestProfile(RenditionReferencesTest.Profile.class)
class RenditionReferencesTest {

  @Inject
  @Any
  InMemoryConnector connector;

  private InMemorySource<CloudEvent> input;
  private InMemorySink<CloudEvent> output;

  @BeforeEach
  void setUp() {
    input = connector.source(Channels.INCOMING_PAGES);
    output = connector.sink(Channels.ADJUSTED_PAGES);
    output.clear();
  }

  @Test
  void refreshesPagesWhenActualRenditionUrlsArriveAndFallsBackOnUnpublish() {
    String subject = "/pages/gallery.html";
    String source = "/external-images/shared.jpg";
    String main = "/image-renditions/published-main.webp";
    input.send(page(subject, source));
    assertThat(image(outputEvent(1), "hero").attr("src")).isEqualTo(source);

    input.send(rendition(source, "main", main, Asset.TYPE_PUBLISHED));
    CloudEvent updated = outputEvent(2);
    assertThat(updated.getSubject()).isEqualTo(subject);
    assertThat(image(updated, "hero").attr("src")).isEqualTo(main);
    assertThat(image(updated, "thumb").attr("data-main-src")).isEqualTo(main);

    String thumbnail = "/image-renditions/published-thumb.webp";
    input.send(rendition(source, "thumbnail", thumbnail, Asset.TYPE_PUBLISHED));
    assertThat(image(outputEvent(3), "thumb").attr("src")).isEqualTo(thumbnail);
    String lightbox = "/image-renditions/published-lightbox.webp";
    input.send(rendition(source, "lightbox", lightbox, Asset.TYPE_PUBLISHED));
    assertThat(image(outputEvent(4), "hero").attr("data-lightbox-src")).isEqualTo(lightbox);

    input.send(rendition(source, "main", main, Asset.TYPE_UNPUBLISHED));
    assertThat(image(outputEvent(5), "hero").attr("src")).isEqualTo(source);

    input.send(CloudEventUtils.eventWithoutData(subject, Page.TYPE_UNPUBLISHED));
    assertThat(outputEvent(6).getType()).isEqualTo(Page.TYPE_UNPUBLISHED);
    input.send(rendition(source, "main", main, Asset.TYPE_PUBLISHED));
    input.send(page("/pages/unrelated.html", "/unrelated.jpg"));
    assertThat(outputEvent(7).getSubject()).isEqualTo("/pages/unrelated.html");
  }

  @Test
  void usesTheCurrentProfileAndStopsTrackingReplacedImages() {
    String subject = "/pages/replace.html";
    String source = "/original.jpg";
    input.send(rendition(source, "main", "/main-v1.webp", Asset.TYPE_PUBLISHED));
    input.send(rendition(source, "main", "/main-v2.webp", Asset.TYPE_PUBLISHED));
    input.send(rendition(source, "main", "/main-v1.webp", Asset.TYPE_UNPUBLISHED));
    input.send(page(subject, source));
    assertThat(image(outputEvent(1), "hero").attr("src")).isEqualTo("/main-v2.webp");

    String replacement = "/replacement.jpg";
    input.send(page(subject, replacement));
    assertThat(image(outputEvent(2), "hero").attr("src")).isEqualTo(replacement);
    input.send(rendition(source, "main", "/obsolete.webp", Asset.TYPE_PUBLISHED));
    input.send(rendition(replacement, "main", "/replacement.webp", Asset.TYPE_PUBLISHED));
    assertThat(image(outputEvent(3), "hero").attr("src")).isEqualTo("/replacement.webp");
  }

  @Test
  void keepsRenditionsScopedToThePageNamespace() {
    String source = "/same-path.jpg";
    String pagePath = "/pages/gallery.html";
    String firstPage = CloudEventUtils.createNamespacedSubject("first", pagePath);
    String secondPage = CloudEventUtils.createNamespacedSubject("second", pagePath);
    input.send(page(firstPage, source));
    assertThat(outputEvent(1).getSubject()).isEqualTo(firstPage);
    input.send(page(secondPage, source));
    assertThat(outputEvent(2).getSubject()).isEqualTo(secondPage);

    String firstSource = CloudEventUtils.createNamespacedSubject("first", source);
    String renditionUrl = "/first-main.webp";
    String renditionSubject = CloudEventUtils.createNamespacedSubject("first", renditionUrl);
    input.send(rendition(firstSource, "main", renditionSubject, Asset.TYPE_PUBLISHED));
    CloudEvent result = outputEvent(3);
    assertThat(result.getSubject()).isEqualTo(firstPage);
    assertThat(image(result, "hero").attr("src")).isEqualTo(renditionUrl);
    input.send(page(secondPage, source));
    assertThat(image(outputEvent(4), "hero").attr("src")).isEqualTo(source);
  }

  @Test
  void ignoresAnOlderPagePublishAfterUnpublish() {
    String subject = "/pages/unpublished.html";
    String source = "/unpublished-source.jpg";
    CloudEvent stale = page(subject, source);
    input.send(stale);
    assertThat(outputEvent(1).getSubject()).isEqualTo(subject);

    input.send(CloudEventUtils.eventWithoutData(
        subject, Page.TYPE_UNPUBLISHED, stale.getTime().plusSeconds(1)));
    assertThat(outputEvent(2).getType()).isEqualTo(Page.TYPE_UNPUBLISHED);
    input.send(stale);
    input.send(rendition(source, "main", "/unpublished-main.webp", Asset.TYPE_PUBLISHED));
    input.send(page("/pages/version-barrier.html", "/other.jpg"));
    assertThat(outputEvent(3).getSubject()).isEqualTo("/pages/version-barrier.html");
  }

  @Test
  void rejectsDelayedPublishOfRemovedReplacementUrl() {
    String source = "/replacement-source.jpg";
    String oldUrl = "/replacement-main-v1.webp";
    String newUrl = "/replacement-main-v2.webp";
    input.send(rendition(source, "main", oldUrl, Asset.TYPE_PUBLISHED));
    CloudEvent delayed = rendition(source, "main", newUrl, Asset.TYPE_PUBLISHED);
    input.send(CloudEventBuilder.v1(rendition(source, "main", newUrl, Asset.TYPE_UNPUBLISHED))
        .withTime(delayed.getTime().plusSeconds(1)).build());
    input.send(delayed);
    input.send(page("/pages/replacement-order.html", source));
    assertThat(image(outputEvent(1), "hero").attr("src")).isEqualTo(oldUrl);
  }

  @Test
  void clearsRemovedProfilesAndKeepsSourceUnpublishAsAnOrderingBarrier() {
    String subject = "/pages/profile-removal.html";
    String source = "/profile-removal-source.jpg";
    CloudEvent lightbox = CloudEventBuilder.v1(
            rendition(source, "lightbox", "/retained-lightbox.webp", Asset.TYPE_PUBLISHED))
        .withExtension(RenditionReference.ACTIVE_PROFILES, "main,lightbox").build();
    input.send(lightbox);
    input.send(page(subject, source));
    assertThat(image(outputEvent(1), "hero").attr("data-lightbox-src"))
        .isEqualTo("/retained-lightbox.webp");

    String mainUrl = "/profile-removal-main.webp";
    OffsetDateTime updatedTime = lightbox.getTime().plusSeconds(1);
    input.send(CloudEventBuilder.v1(rendition(source, "main", mainUrl, Asset.TYPE_PUBLISHED))
        .withTime(updatedTime)
        .withExtension(RenditionReference.ACTIVE_PROFILES, "main").build());
    assertThat(image(outputEvent(2), "hero").attr("data-lightbox-src")).isEmpty();
    input.send(CloudEventBuilder.v1(rendition(source, "main", mainUrl, Asset.TYPE_UNPUBLISHED))
        .withTime(updatedTime.plusSeconds(1))
        .withExtension(RenditionReference.SOURCE_UNPUBLISHED, true).build());
    assertThat(image(outputEvent(3), "hero").attr("src")).isEqualTo(source);
    assertThat(image(outputEvent(3), "hero").attr("data-lightbox-src")).isEmpty();
  }

  @Test
  void originalImageUnpublishInvalidatesPreviouslyPublishedProfiles() {
    String subject = "/pages/source-unpublish.html";
    String source = "/source-unpublish.jpg";
    CloudEvent lightbox = rendition(
        source, "lightbox", "/source-unpublish-lightbox.webp", Asset.TYPE_PUBLISHED);
    input.send(lightbox);
    input.send(page(subject, source));
    assertThat(image(outputEvent(1), "hero").attr("data-lightbox-src"))
        .isEqualTo(lightbox.getSubject());

    CloudEvent sourceRemoved = rendition(
        source, "main", "/main-from-current-config.webp", Asset.TYPE_UNPUBLISHED);
    input.send(CloudEventBuilder.v1(sourceRemoved).withTime(lightbox.getTime().plusSeconds(1))
        .withExtension(RenditionReference.SOURCE_UNPUBLISHED, true).build());
    assertThat(image(outputEvent(2), "hero").attr("data-lightbox-src")).isEmpty();
    input.send(lightbox);
    assertThat(image(outputEvent(3), "hero").attr("data-lightbox-src")).isEmpty();
  }

  @Test
  void forwardsOrdinaryAssetEventsWhenRenditionLookupsAreEnabled() {
    CloudEvent asset = CloudEventUtils.eventWithoutData("/ordinary.jpg", Asset.TYPE_UNPUBLISHED);
    input.send(asset);
    assertThat(outputEvent(1)).isSameAs(asset);
  }

  private CloudEvent outputEvent(int index) {
    await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
        assertThat(output.received()).hasSize(index));
    return output.received().get(index - 1).getPayload();
  }

  private static Element image(CloudEvent event, String id) {
    return Jsoup.parse(CloudEventUtils.getData(event, Page.class).getContentAsString())
        .getElementById(id);
  }

  private static CloudEvent page(String subject, String source) {
    String html = """
        <img id="hero" src="%1$s" data-rendition-source="%1$s"
             data-rendition-src="main" data-rendition-lightbox="lightbox">
        <img id="thumb" src="%1$s" data-main-src="%1$s" data-rendition-source="%1$s"
             data-rendition-src="thumbnail" data-rendition-main="main">
        """.formatted(source);
    return CloudEventUtils.eventWithData(subject, Page.TYPE_PUBLISHED,
        new Page(html, "page/product"));
  }

  private static CloudEvent rendition(String source, String profile, String url, String type) {
    return CloudEventBuilder.v1(CloudEventUtils.eventWithoutData(url, type))
        .withExtension(RenditionReference.SOURCE, source)
        .withExtension(RenditionReference.PROFILE, profile).build();
  }

  public static class Profile implements QuarkusTestProfile {

    @Override
    public Map<String, String> getConfigOverrides() {
      return Map.of(
          "streamx.blueprints.local-references-rewriter.rendition-references-enabled", "true",
          "streamx.blueprints.local-references-rewriter.processed-page-path-pattern", ".*");
    }
  }
}
