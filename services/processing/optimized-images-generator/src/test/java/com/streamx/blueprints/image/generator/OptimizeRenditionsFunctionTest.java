package com.streamx.blueprints.image.generator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

import com.sksamuel.scrimage.ImmutableImage;
import com.streamx.blueprints.cloudevents.utils.CloudEventUtils;
import com.streamx.blueprints.data.Asset;
import com.streamx.blueprints.data.OptimizedAsset;
import com.streamx.blueprints.data.RenditionReference;
import com.streamx.blueprints.image.generator.configuration.Configuration;
import com.streamx.blueprints.image.generator.configuration.Configuration.Profile;
import io.cloudevents.CloudEvent;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.config.EnvConfigSource;
import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfigBuilder;
import io.smallrye.reactive.messaging.Targeted;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.jboss.logging.Logger;
import org.junit.jupiter.api.Test;

@QuarkusTest
class OptimizeRenditionsFunctionTest {

  private static final String SUBJECT = "store:/media/catalog/product/image.png";

  @Test
  void acceptsLegacyEnvironmentWithoutAnyRenditionProperties() {
    String prefix = "STREAMX_BLUEPRINTS_OPTIMIZED_IMAGES_GENERATOR_";
    Configuration config = new SmallRyeConfigBuilder()
        .withSources(new EnvConfigSource(Map.of(
            prefix + "PROCESSED_IMAGE_PATH_PATTERN", ".*",
            prefix + "WEBP_CONVERSION_SPEED", "4",
            prefix + "WEBP_CONVERSION_QUALITY", "50",
            prefix + "WEBP_CONVERSION_METHOD", "6",
            prefix + "WEBP_CONVERSION_LOSSLESS", "true",
            prefix + "WEBP_CONVERSION_NO_ALPHA", "true"), 300))
        .withMapping(Configuration.class).build().getConfigMapping(Configuration.class);

    assertThat(config.renditions().enabled()).isFalse();
    assertThat(config.forwardOriginals()).isEmpty();
    assertThat(config.optimizedImageFileNameSuffix()).isEqualTo("-optimized");
    assertThat(config.webpConversion().speed()).isEqualTo(4);
    assertThat(config.webpConversion().quality()).isEqualTo(50);
    assertThat(config.webpConversion().method()).isEqualTo(6);
    assertThat(config.webpConversion().lossless()).isTrue();
    assertThat(config.webpConversion().noAlpha()).isTrue();
  }

  @Test
  void publishesIndependentWebpRenditionsAndKeepsLegacyOutput() throws Exception {
    OptimizeImageFunction function = configure(false);
    CloudEvent source = publish(SUBJECT, png(320, 180));

    List<Targeted> outputs = process(function, source);
    var delivery = deliveryAssets(outputs);
    assertThat(delivery).hasSize(3);
    assertThat(delivery).extracting(CloudEvent::getSubject).containsExactly(
        SUBJECT + "-thumbnail-160-q75.webp",
        SUBJECT + "-main-1200-q82.webp",
        SUBJECT + "-lightbox-1920-q85.webp");
    assertThat(delivery).allSatisfy(event -> {
      assertThat(event.getType()).isEqualTo(Asset.TYPE_PUBLISHED);
      assertThat(event.getTime()).isEqualTo(source.getTime());
      assertThat(event.getExtension(RenditionReference.ACTIVE_PROFILES))
          .isEqualTo("thumbnail,main,lightbox");
      assertThat(event.getExtension(RenditionReference.SOURCE)).isEqualTo(SUBJECT);
    });
    assertThat(delivery).extracting(event -> event.getExtension(RenditionReference.PROFILE))
        .containsExactly("thumbnail", "main", "lightbox");

    assertDimensions(delivery.get(0), 160, 90);
    assertDimensions(delivery.get(1), 320, 180);
    assertDimensions(delivery.get(2), 320, 180);
    assertThat(outputs.stream().map(result -> result.get(Channels.OPTIMIZED_ASSETS))
        .filter(CloudEvent.class::isInstance).map(CloudEvent.class::cast))
        .extracting(CloudEvent::getSubject)
        .containsExactly("store:/media/catalog/product/image-optimized.webp");
  }

  @Test
  void forwardsOriginalsWhenRequestedAndDoesNotFilterUnrelatedAssets() throws IOException {
    OptimizeImageFunction keepOriginal = configure(true);
    CloudEvent source = publish(SUBJECT, png(30, 60));
    var delivery = deliveryAssets(process(keepOriginal, source));
    assertThat(delivery).hasSize(4);
    assertThat(delivery.getFirst()).isSameAs(source);
    assertDimensions(delivery.get(1), 30, 60);

    CloudEvent unrelated = publish("/downloads/document.pdf", new byte[]{1, 2, 3});
    assertThat(deliveryAssets(process(configure(false), unrelated))).containsExactly(unrelated);
  }

  @Test
  void leavesOriginalDeliveryToTheExistingRelayWhenForwardingIsDisabled() throws IOException {
    OptimizeImageFunction function = configure(true, true, false);
    CloudEvent source = publish(SUBJECT, png(320, 180));
    assertThat(deliveryAssets(process(function, source))).hasSize(3);

    CloudEvent unrelated = publish("/downloads/document.pdf", new byte[]{1, 2, 3});
    assertThat(process(function, unrelated)).isEmpty();
  }

  @Test
  void forwardsOriginalsWithoutRenditionsOnlyWhenExplicitlyRoutedThroughTheGenerator()
      throws IOException {
    CloudEvent source = publish(SUBJECT, png(320, 180));
    var legacy = process(configure(false, false, false), source);
    var routed = process(configure(false, false, true), source);

    assertThat(deliveryAssets(legacy)).isEmpty();
    assertThat(deliveryAssets(routed)).containsExactly(source);
    assertThat(legacy).hasSize(1);
    assertThat(routed).hasSize(2);
    CloudEvent legacyOutput = (CloudEvent) legacy.getFirst().get(Channels.OPTIMIZED_ASSETS);
    CloudEvent routedOutput = (CloudEvent) routed.getLast().get(Channels.OPTIMIZED_ASSETS);
    assertThat(routedOutput.getSubject()).isEqualTo(legacyOutput.getSubject());
    assertThat(routedOutput.getType()).isEqualTo(legacyOutput.getType());
    assertThat(routedOutput.getTime()).isEqualTo(source.getTime());
    assertThat(routedOutput.getData().toBytes()).isEqualTo(legacyOutput.getData().toBytes());
  }

  @Test
  void updatesUseTheSameSubjectsAndExplicitAssetUnpublishRemovesCurrentRenditions()
      throws IOException {
    OptimizeImageFunction function = configure(false);
    CloudEvent first = publish(SUBJECT, png(320, 180));
    var original = deliveryAssets(process(function, first));
    var retried = deliveryAssets(process(function, first));
    assertThat(retried).extracting(CloudEvent::getSubject)
        .containsExactlyElementsOf(original.stream().map(CloudEvent::getSubject).toList());
    assertThat(assetBytes(retried.getFirst())).isEqualTo(assetBytes(original.getFirst()));
    var updated = deliveryAssets(process(function, publish(SUBJECT, png(320, 240))));
    assertThat(updated).extracting(CloudEvent::getSubject)
        .containsExactlyElementsOf(original.stream().map(CloudEvent::getSubject).toList());
    assertDimensions(updated.getFirst(), 160, 120);

    CloudEvent unpublish = CloudEventUtils.eventCopyWithoutData(first)
        .withType(Asset.TYPE_UNPUBLISHED).build();
    List<Targeted> outputs = process(function, unpublish);
    assertThat(deliveryAssets(outputs)).extracting(CloudEvent::getSubject)
        .containsExactlyElementsOf(original.stream().map(CloudEvent::getSubject).toList());
    assertThat(deliveryAssets(outputs)).allSatisfy(event -> {
      assertThat(event.getType()).isEqualTo(Asset.TYPE_UNPUBLISHED);
      assertThat(event.getData()).isNull();
      assertThat(event.getExtension(RenditionReference.SOURCE_UNPUBLISHED)).isEqualTo(true);
      assertThat(event.getExtension(RenditionReference.SOURCE)).isEqualTo(SUBJECT);
    });
    assertThat(deliveryAssets(outputs))
        .extracting(event -> event.getExtension(RenditionReference.PROFILE))
        .containsExactly("thumbnail", "main", "lightbox");
    CloudEvent legacy = (CloudEvent) outputs.getFirst().get(Channels.OPTIMIZED_ASSETS);
    assertThat(legacy.getType()).isEqualTo(OptimizedAsset.TYPE_UNPUBLISHED);
  }

  @Test
  void invalidImageDoesNotPreventTheNextAssetFromProcessing() throws IOException {
    OptimizeImageFunction function = configure(false);
    assertThat(process(function, publish(SUBJECT, new byte[]{1, 2, 3}))).isEmpty();
    assertThat(deliveryAssets(process(function, publish(SUBJECT, png(100, 200))))).hasSize(3);
    CloudEvent invalid = publish(SUBJECT, new byte[]{1, 2, 3});
    assertThat(deliveryAssets(process(configure(true), invalid))).containsExactly(invalid);
  }

  @Test
  void keepsSuccessfulRenditionsAfterProfileFailure() throws IOException {
    OptimizeImageFunction function = configure(false);
    function.imageOptimizer = spy(function.imageOptimizer);
    doThrow(new IOException("test encoder failure")).when(function.imageOptimizer)
        .encode(any(), argThat(profile -> profile != null && profile.name().equals("main")));

    var outputs = process(function, publish(SUBJECT, png(320, 180)));

    verify(function.imageOptimizer).prepare(any());
    assertThat(deliveryAssets(outputs)).extracting(CloudEvent::getSubject).containsExactly(
        SUBJECT + "-thumbnail-160-q75.webp",
        SUBJECT + "-lightbox-1920-q85.webp");
  }

  @Test
  void preservesTheFullSourceAssetKeyInTheRenditionSubject() throws IOException {
    OptimizeImageFunction function = configure(false);
    String pngSubject = "store:/media/catalog/product/chair.front.png";
    String jpgSubject = "store:/media/catalog/product/chair.front.jpg";

    assertThat(deliveryAssets(process(function, publish(pngSubject, png(16, 16)))))
        .extracting(CloudEvent::getSubject)
        .contains(pngSubject + "-thumbnail-160-q75.webp");
    assertThat(deliveryAssets(process(function, publish(jpgSubject, png(16, 16)))))
        .extracting(CloudEvent::getSubject)
        .contains(jpgSubject + "-thumbnail-160-q75.webp");
  }

  @Test
  void rejectsBadProfilesAndSeparatesConfigurationIdentities() {
    assertThatThrownBy(() -> RenditionProfile.validate(List.of()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> RenditionProfile.validate(List.of(
        profile("same", 160, "webp", 75), profile("same", 320, "webp", 90))))
        .isInstanceOf(IllegalArgumentException.class);
    for (Profile invalid : List.of(profile("../main", 160, "webp", 75),
        profile("main", 0, "webp", 75), profile("main", 16384, "webp", 75),
        profile("main", 160, "gif", 75), profile("main", 160, "webp", 101))) {
      assertThatThrownBy(() -> RenditionProfile.validate(List.of(invalid)))
          .isInstanceOf(IllegalArgumentException.class);
    }
    var format = RenditionProfile.Format.WEBP;
    assertThat(new RenditionProfile("main", 160, format, 75).fileName())
        .isNotEqualTo(new RenditionProfile("main", 160, format, 76).fileName())
        .isNotEqualTo(new RenditionProfile("main", 161, format, 75).fileName());
  }

  private static OptimizeImageFunction configure(boolean keepOriginal) {
    return configure(true, keepOriginal, null);
  }

  private static OptimizeImageFunction configure(boolean enabled, boolean keepOriginal,
      Boolean forwardOriginals) {
    String prefix = "streamx.blueprints.optimized-images-generator.";
    Map<String, String> properties = new HashMap<>(Map.ofEntries(
        Map.entry(prefix + "processed-image-path-pattern", ".*\\.(png|jpg)$"),
        Map.entry(prefix + "renditions.enabled", String.valueOf(enabled)),
        Map.entry(prefix + "renditions.path-pattern", "/media/catalog/product/.*"),
        Map.entry(prefix + "renditions.profiles[0].name", "thumbnail"),
        Map.entry(prefix + "renditions.profiles[0].width", "160"),
        Map.entry(prefix + "renditions.profiles[0].format", "webp"),
        Map.entry(prefix + "renditions.profiles[0].quality", "75"),
        Map.entry(prefix + "renditions.profiles[1].name", "main"),
        Map.entry(prefix + "renditions.profiles[1].width", "1200"),
        Map.entry(prefix + "renditions.profiles[1].format", "webp"),
        Map.entry(prefix + "renditions.profiles[1].quality", "82"),
        Map.entry(prefix + "renditions.profiles[2].name", "lightbox"),
        Map.entry(prefix + "renditions.profiles[2].width", "1920"),
        Map.entry(prefix + "renditions.profiles[2].format", "webp"),
        Map.entry(prefix + "renditions.profiles[2].quality", "85")));
    if (forwardOriginals != null) {
      properties.put(prefix + "forward-originals", forwardOriginals.toString());
    }
    if (keepOriginal) {
      properties.put(prefix + "renditions.keep-original", "true");
    }
    Configuration config = new SmallRyeConfigBuilder()
        .withSources(new PropertiesConfigSource(properties, "test", 100))
        .withMapping(Configuration.class).build().getConfigMapping(Configuration.class);
    ImageOptimizer optimizer = new ImageOptimizer();
    optimizer.configuration = config;
    optimizer.init();
    OptimizeImageFunction function = new OptimizeImageFunction();
    function.configuration = config;
    function.imageOptimizer = optimizer;
    function.log = Logger.getLogger(OptimizeImageFunction.class);
    function.init();
    return function;
  }

  private static List<Targeted> process(OptimizeImageFunction function, CloudEvent event) {
    return function.process(event).collect().asList().await().indefinitely();
  }

  private static List<CloudEvent> deliveryAssets(List<Targeted> outputs) {
    return outputs.stream().map(output -> output.get(Channels.DELIVERY_ASSETS))
        .filter(CloudEvent.class::isInstance).map(CloudEvent.class::cast).toList();
  }

  private static CloudEvent publish(String subject, byte[] png) {
    return CloudEventUtils.eventWithData(
        subject, Asset.TYPE_PUBLISHED, new Asset(png, "asset/image"));
  }

  private static byte[] png(int width, int height) throws IOException {
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "png", output);
    return output.toByteArray();
  }

  private static void assertDimensions(CloudEvent event, int width, int height) throws IOException {
    byte[] bytes = assetBytes(event);
    assertThat(bytes).startsWith((byte) 'R', (byte) 'I', (byte) 'F', (byte) 'F');
    assertThat(new String(bytes, 8, 4, java.nio.charset.StandardCharsets.US_ASCII))
        .isEqualTo("WEBP");
    var image = ImmutableImage.loader().fromBytes(bytes);
    assertThat(image.width).isEqualTo(width);
    assertThat(image.height).isEqualTo(height);
  }

  private static byte[] assetBytes(CloudEvent event) {
    return CloudEventUtils.getData(event, Asset.class).getContentAsBytes();
  }

  private static Profile profile(String name, int width, String format, int quality) {
    record TestProfile(String name, int width, String format, int quality) implements Profile {
    }

    return new TestProfile(name, width, format, quality);
  }
}
