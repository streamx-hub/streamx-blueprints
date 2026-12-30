package com.streamx.blueprints.image.generator;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.streamx.blueprints.cloudevents.utils.CloudEventUtils;
import com.streamx.blueprints.data.Asset;
import com.streamx.blueprints.data.OptimizedAsset;
import com.streamx.blueprints.image.generator.OptimizedImagesGeneratorIT.IntegrationTestProfile;
import com.streamx.blueprints.test.integration.BaseQuarkusIntegrationTest;
import com.streamx.blueprints.test.integration.BaseQuarkusIntegrationTestProfile;
import com.streamx.blueprints.test.integration.CloudEventsSerialization;
import io.cloudevents.CloudEvent;
import io.quarkus.test.junit.QuarkusIntegrationTest;
import io.quarkus.test.junit.TestProfile;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import org.apache.commons.io.FileUtils;
import org.junit.jupiter.api.Test;

@QuarkusIntegrationTest
@TestProfile(IntegrationTestProfile.class)
public class OptimizedImagesGeneratorIT extends BaseQuarkusIntegrationTest {

  @Test
  void shouldGenerateOptimizedImage() throws IOException {
    // given
    File testImageFile = new File("src/test/resources/ds.png");
    String subject = CloudEventUtils.createNamespacedSubject("logos", testImageFile.getName());
    Asset asset = new Asset(FileUtils.readFileToByteArray(testImageFile), "test-image");
    CloudEvent sourceEvent = CloudEventUtils.eventWithData(subject, Asset.TYPE_PUBLISHED, asset);

    // when
    sendEvent(sourceEvent, Channels.INCOMING_ASSETS);

    // then
    CloudEvent outgoingEvent = waitForResponseEvent(Channels.OPTIMIZED_ASSETS);
    assertOutgoingEvent(outgoingEvent, sourceEvent, asset);
  }

  @Test
  void shouldRejectTheInputWhenOptimizedAssetDeliveryFails() throws Exception {
    wiremock.register(post(urlEqualTo("/" + Channels.OPTIMIZED_ASSETS))
        .atPriority(1).willReturn(aResponse().withStatus(500)));
    File testImage = new File("src/test/resources/ds.png");
    Asset asset = new Asset(FileUtils.readFileToByteArray(testImage), "test-image");
    CloudEvent source = CloudEventUtils.eventWithData("logos:ds.png", Asset.TYPE_PUBLISHED, asset);
    HttpRequest request = HttpRequest.newBuilder(
            URI.create(SERVICE_BASE_URL + "/" + Channels.INCOMING_ASSETS))
        .timeout(Duration.ofSeconds(10))
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(CloudEventsSerialization.serialize(source)))
        .build();

    try (HttpClient client = HttpClient.newHttpClient()) {
      HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
      assertThat(response.statusCode()).isEqualTo(202);
      assertThat(response.body()).endsWith("NACK");
    }
  }

  private static void assertOutgoingEvent(CloudEvent outgoingEvent, CloudEvent sourceEvent,
      Asset sourceAsset) {
    assertThat(outgoingEvent.getId()).isNotEqualTo(sourceEvent.getId());
    assertThat(outgoingEvent.getSource()).asString().isEqualTo("optimized-images-generator");
    assertThat(outgoingEvent.getSubject())
        .isNotEqualTo(sourceEvent.getSubject())
        .endsWith("-optimized.webp");
    assertThat(outgoingEvent.getType()).isEqualTo(OptimizedAsset.TYPE_PUBLISHED);
    assertThat(outgoingEvent.getTime()).isEqualTo(sourceEvent.getTime());
    assertThat(outgoingEvent.getDataContentType()).isEqualTo(sourceEvent.getDataContentType());

    var outgoingResource = CloudEventUtils.getData(outgoingEvent, OptimizedAsset.class);
    assertThat(outgoingResource).isNotNull();
    assertThat(outgoingResource.getType()).isEqualTo(sourceAsset.getType());
    assertThat(outgoingResource.getContent()).isNotEqualTo(sourceAsset.getContent());
    assertThat(outgoingResource.getOriginalPath()).isEqualTo(sourceEvent.getSubject());
  }

  public static class IntegrationTestProfile extends BaseQuarkusIntegrationTestProfile {

    @Override
    protected Map<String, String> getServiceConfigProperties() {
      return Map.of(
          "streamx.blueprints.optimized-images-generator.processed-image-path-pattern", ".*"
      );
    }
  }
}