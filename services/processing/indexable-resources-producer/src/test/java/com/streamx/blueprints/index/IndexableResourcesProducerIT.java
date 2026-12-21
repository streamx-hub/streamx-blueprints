package com.streamx.blueprints.index;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.streamx.blueprints.cloudevents.utils.CloudEventUtils;
import com.streamx.blueprints.data.Fragment;
import com.streamx.blueprints.data.IndexableResource;
import com.streamx.blueprints.data.IndexableResourceFragment;
import com.streamx.blueprints.data.Page;
import com.streamx.blueprints.data.WebResource;
import com.streamx.blueprints.index.IndexableResourcesProducerIT.IntegrationTestProfile;
import com.streamx.blueprints.test.integration.BaseQuarkusIntegrationTest;
import com.streamx.blueprints.test.integration.BaseQuarkusIntegrationTestProfile;
import io.cloudevents.CloudEvent;
import io.quarkus.test.junit.QuarkusIntegrationTest;
import io.quarkus.test.junit.TestProfile;
import java.io.IOException;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@QuarkusIntegrationTest
@TestProfile(IntegrationTestProfile.class)
public class IndexableResourcesProducerIT extends BaseQuarkusIntegrationTest {

  @BeforeEach
  void clearOutgoingRequests() {
    wiremock.resetRequests();
  }

  @Test
  void shouldProduceIndexableResource() {
    // given
    Page page = new Page("<meta property=\"facets:technology\" content=\"salesforce\">"
        + "<meta property=\"facets:category\" content=\"Electronics>Phone>iOS\"><b>Hello World</b>",
        "test-page");
    String key = "pages/test-page.html";
    CloudEvent sourceEvent = CloudEventUtils.eventWithData(key, Page.TYPE_PUBLISHED, page);

    // when
    sendEvent(sourceEvent, Channels.INCOMING_PAGES);

    // then
    String expectedJson =
        "{\"title\":\"pages/test-page.html\",\"content\":\"<meta property=\\\"facets:technology\\\""
            + " content=\\\"salesforce\\\"><meta property=\\\"facets:category\\\" "
            + "content=\\\"Electronics>Phone>iOS\\\"><b>Hello World</b>\","
            + "\"facets\":{\"category_level1\":\"Phone\",\"category_hierarchy\":"
            + "[\"Electronics\",\"Electronics>Phone\",\"Electronics>Phone>iOS\"],"
            + "\"category_level2\":\"iOS\",\"technology_hierarchy\":[\"salesforce\"],"
            + "\"category_level0\":\"Electronics\",\"technology_path\":\"salesforce\","
            + "\"category_path\":\"Electronics>Phone>iOS\",\"technology_level0\":\"salesforce\"},"
            + "\"fields\":{}}";

    CloudEvent outgoingEvent = waitForResponseEvent(Channels.INDEXABLE_RESOURCES);
    assertOutgoingEvent(outgoingEvent, sourceEvent, page,
        IndexableResource.TYPE_PUBLISHED,
        expectedJson
    );
  }

  @Test
  void shouldIndexPageWithInlineBase64Image() throws IOException {
    String png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGOQaPgP"
        + "AAJLAZjfcnIjAAAAAElFTkSuQmCC";
    String html = """
        <!DOCTYPE html>
        <html>
          <head>
            <title>Garden guide</title>
            <meta property="facets:topic" content="Gardening">
          </head>
          <body>
            <p>Prepare the soil.</p>
            <img src="data:image/png;base64,%s" alt="Seedling">
            <p>Water the seeds.</p>
          </body>
        </html>
        """.formatted(png);
    Page page = new Page(html, "test-page");
    CloudEvent sourceEvent = CloudEventUtils.eventWithData(
        "pages/garden-guide.html", Page.TYPE_PUBLISHED, page);

    sendEvent(sourceEvent, Channels.INCOMING_PAGES);

    CloudEvent outgoingEvent = waitForResponseEvent(Channels.INDEXABLE_RESOURCES);
    assertThat(outgoingEvent.getSubject()).isEqualTo(sourceEvent.getSubject());
    assertThat(outgoingEvent.getType()).isEqualTo(IndexableResource.TYPE_PUBLISHED);
    var resource = CloudEventUtils.getData(outgoingEvent, IndexableResource.class);
    assertThat(resource).isNotNull();
    var indexed = new ObjectMapper().readValue(resource.getContentAsString(),
        IndexableResourceContent.class);
    assertThat(indexed.title()).isEqualTo("Garden guide");
    assertThat(indexed.facets()).containsEntry("topic_path", "Gardening");
    assertThat(indexed.content())
        .containsSubsequence("Prepare the soil.", "Water the seeds.")
        .doesNotContain("data:image/png;base64", png);
  }

  @Test
  void shouldProduceIndexableResourceFragment() {
    // given
    Fragment fragment = new Fragment("<b>Header</b>", "test-fragment");
    String key = "fragments/test-fragment.html";
    CloudEvent sourceEvent = CloudEventUtils.eventWithData(key, Fragment.TYPE_PUBLISHED, fragment);

    // when
    sendEvent(sourceEvent, Channels.INCOMING_FRAGMENTS);

    // then
    CloudEvent outgoingEvent = waitForResponseEvent(Channels.INDEXABLE_RESOURCE_FRAGMENTS);
    assertOutgoingEvent(outgoingEvent, sourceEvent, fragment,
        IndexableResourceFragment.TYPE_PUBLISHED,
        """
            {"content":"<b>Header</b>"}"""
    );
  }

  private static void assertOutgoingEvent(CloudEvent outgoingEvent, CloudEvent sourceEvent,
      WebResource sourceResource, String expectedEventType, String expectedOutgoingContent) {
    assertThat(outgoingEvent.getId()).isNotEqualTo(sourceEvent.getId());
    assertThat(outgoingEvent.getSource()).asString().isEqualTo("indexable-resources-producer");
    assertThat(outgoingEvent.getSubject()).isEqualTo(sourceEvent.getSubject());
    assertThat(outgoingEvent.getType()).isEqualTo(expectedEventType);
    assertThat(outgoingEvent.getTime()).isEqualTo(sourceEvent.getTime());
    assertThat(outgoingEvent.getDataContentType()).isEqualTo(sourceEvent.getDataContentType());

    var outgoingResource = CloudEventUtils.getData(outgoingEvent, IndexableResource.class);
    assertThat(outgoingResource).isNotNull();
    assertThat(outgoingResource.getType()).isEqualTo(sourceResource.getType());
    assertThat(outgoingResource.getContentAsString())
        .isNotEqualTo(sourceResource.getContentAsString())
        .isEqualTo(expectedOutgoingContent);
  }

  public static class IntegrationTestProfile extends BaseQuarkusIntegrationTestProfile {

    @Override
    protected Map<String, String> getServiceConfigProperties() {
      Map<String, String> properties = getConfigPropertiesFromYaml("application-test.yaml");
      properties.put("streamx.blueprints.indexable-resources-producer.index-fragments", "true");
      return properties;
    }
  }
}