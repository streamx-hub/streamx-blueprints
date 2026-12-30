package com.streamx.blueprints.image.renditions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.streamx.blueprints.cloudevents.utils.CloudEventUtils;
import com.streamx.blueprints.data.Asset;
import io.cloudevents.CloudEvent;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

@QuarkusTest
class GenerateRenditionsFunctionTest {

  @Inject
  GenerateRenditionsFunction generator;

  @Test
  void publishesAndUnpublishesRenditionsAtTheSameNamespacedPaths() throws IOException {
    var image = new BufferedImage(40, 20, BufferedImage.TYPE_INT_ARGB);
    var png = new ByteArrayOutputStream();
    ImageIO.write(image, "png", png);
    String source = "store:/images/chair.v2.png";
    var sourceAsset = new Asset(png.toByteArray(), "image/png");
    List<CloudEvent> events = collect(
        CloudEventUtils.eventWithData(source, Asset.TYPE_PUBLISHED, sourceAsset));

    assertThat(events).hasSize(2).allSatisfy(event -> {
      assertThat(event.getType()).isEqualTo(Asset.TYPE_PUBLISHED);
      Asset asset = CloudEventUtils.getData(event, Asset.class);
      assertThat(asset.getType()).isEqualTo("image/png");
      try (var bytes = new ByteArrayInputStream(asset.getContentAsBytes())) {
        BufferedImage rendition = ImageIO.read(bytes);
        assertThat(rendition.getColorModel().hasAlpha()).isTrue();
        if (event.getSubject().contains("/thumbnail/")) {
          assertThat(rendition.getWidth()).isEqualTo(16);
          assertThat(rendition.getHeight()).isEqualTo(8);
        } else {
          assertThat(rendition.getWidth()).isEqualTo(40);
          assertThat(rendition.getHeight()).isEqualTo(20);
        }
      }
    });
    assertThat(events).extracting(CloudEvent::getSubject).containsExactlyInAnyOrder(
        "store:/_renditions/thumbnail/images/chair.v2.png/image.png",
        "store:/_renditions/main/images/chair.v2.png/image.png"
    );

    List<CloudEvent> removed = collect(
        CloudEventUtils.eventWithoutData(source, Asset.TYPE_UNPUBLISHED));
    assertThat(removed).allMatch(event -> Asset.TYPE_UNPUBLISHED.equals(event.getType()))
        .extracting(CloudEvent::getSubject)
        .containsExactlyInAnyOrderElementsOf(events.stream().map(CloudEvent::getSubject).toList());
    assertThat(collect(
        CloudEventUtils.eventWithData("/other/chair.png", Asset.TYPE_PUBLISHED, sourceAsset)))
        .isEmpty();
  }

  @Test
  void appliesExifOrientationBeforeResizing() throws IOException {
    var jpeg = new ByteArrayOutputStream();
    ImageIO.write(new BufferedImage(40, 20, BufferedImage.TYPE_INT_RGB), "jpeg", jpeg);
    byte[] original = jpeg.toByteArray();

    // Insert an EXIF APP1 segment with orientation 6 (90 degrees clockwise) after the SOI marker.
    byte[] orientation = HexFormat.of().parseHex(
        "ffe100224578696600004d4d002a00000008000101120003000000010006000000000000");
    var rotatedJpeg = new ByteArrayOutputStream();
    rotatedJpeg.write(original, 0, 2);
    rotatedJpeg.write(orientation);
    rotatedJpeg.write(original, 2, original.length - 2);

    var input = new Asset(rotatedJpeg.toByteArray(), "image/jpeg");
    List<CloudEvent> events = collect(
        CloudEventUtils.eventWithData("/images/chair.jpg", Asset.TYPE_PUBLISHED, input));
    assertThat(events).filteredOn(event -> event.getSubject().startsWith("/_renditions/thumbnail/"))
        .singleElement().satisfies(event -> {
          Asset rendition = CloudEventUtils.getData(event, Asset.class);
          BufferedImage png = ImageIO.read(new ByteArrayInputStream(rendition.getContentAsBytes()));
          assertThat(png.getWidth()).isEqualTo(16);
          assertThat(png.getHeight()).isEqualTo(32);
        });
  }

  @Test
  void ignoresUnsupportedEventsAndEmptyOrInvalidImages() {
    assertThat(collect(CloudEventUtils.eventWithoutData("/images/chair.jpg", "other.event")))
        .isEmpty();
    assertThat(collect(CloudEventUtils.eventWithoutData("/images/chair.jpg", Asset.TYPE_PUBLISHED)))
        .isEmpty();
    assertThat(collect(CloudEventUtils.eventWithData("/images/chair.jpg", Asset.TYPE_PUBLISHED,
        new Asset(new byte[0], "image/jpeg")))).isEmpty();
    assertThat(collect(CloudEventUtils.eventWithData("/images/chair.jpg", Asset.TYPE_PUBLISHED,
        new Asset(new byte[]{1, 2, 3}, "image/jpeg")))).isEmpty();
  }

  @Test
  void rejectsInvalidProfileNamesAndWidths() {
    for (var profiles : List.of(Map.of("invalid/name", 16), Map.of("thumbnail", 0))) {
      var configuration = mock(Configuration.class);
      when(configuration.pathPattern()).thenReturn("/images/.*");
      when(configuration.widths()).thenReturn(profiles);
      var invalidGenerator = new GenerateRenditionsFunction();
      invalidGenerator.configuration = configuration;
      assertThatThrownBy(invalidGenerator::init)
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("Invalid rendition profile");
    }
  }

  private List<CloudEvent> collect(CloudEvent event) {
    return generator.process(event).collect().asList().await().atMost(Duration.ofSeconds(5));
  }
}
