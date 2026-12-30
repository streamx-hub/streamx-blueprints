package com.streamx.blueprints.rewriter;

import com.streamx.blueprints.data.Asset;
import com.streamx.blueprints.data.RenditionReference;
import com.streamx.blueprints.state.StateRepository;
import io.cloudevents.CloudEvent;
import java.util.Arrays;

final class RenditionSourceIndex {

  private final StateRepository<CloudEvent> events;

  RenditionSourceIndex(StateRepository<CloudEvent> events) {
    this.events = events;
  }

  void register(String source, CloudEvent reference) {
    if (Boolean.TRUE.equals(reference.getExtension(RenditionReference.SOURCE_UNPUBLISHED))) {
      update(sourceUnpublishKey(source), reference);
    }
    if (reference.getExtension(RenditionReference.ACTIVE_PROFILES) instanceof String) {
      update(profileSetKey(source), reference);
    }
  }

  boolean isActive(String source, String role, CloudEvent event) {
    return isAfterSourceUnpublish(source, event) && hasActiveProfile(source, role);
  }

  private boolean isAfterSourceUnpublish(String source, CloudEvent event) {
    CloudEvent unpublish = events.get(sourceUnpublishKey(source));
    return unpublish == null || RenditionEventOrder.compare(event, unpublish) > 0;
  }

  private boolean hasActiveProfile(String source, String role) {
    CloudEvent manifest = events.get(profileSetKey(source));
    return manifest == null || Arrays.asList(
        manifest.getExtension(RenditionReference.ACTIVE_PROFILES).toString().split(","))
        .contains(role);
  }

  private void update(String key, CloudEvent reference) {
    if (RenditionEventOrder.accepts(reference, events.get(key), Asset.TYPE_UNPUBLISHED)) {
      events.put(key, reference);
    }
  }

  private static String sourceUnpublishKey(String source) {
    return "!source-unpublish:" + source;
  }

  private static String profileSetKey(String source) {
    return "!source-profiles:" + source;
  }
}
