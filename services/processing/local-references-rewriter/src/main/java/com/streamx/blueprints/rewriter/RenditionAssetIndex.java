package com.streamx.blueprints.rewriter;

import static com.streamx.blueprints.cloudevents.utils.CloudEventUtils.getSubjectWithoutNamespace;

import com.streamx.blueprints.cloudevents.utils.CloudEventUtils;
import com.streamx.blueprints.data.Asset;
import com.streamx.blueprints.data.RenditionReference;
import com.streamx.blueprints.state.StateRepository;
import io.cloudevents.CloudEvent;
import java.util.Objects;
import java.util.Optional;

final class RenditionAssetIndex {

  private final StateRepository<CloudEvent> events;
  private final RenditionSourceIndex sources;

  RenditionAssetIndex(StateRepository<CloudEvent> events) {
    this.events = events;
    this.sources = new RenditionSourceIndex(events);
  }

  Optional<String> register(CloudEvent event) {
    Object original = event.getExtension(RenditionReference.SOURCE);
    Object profile = event.getExtension(RenditionReference.PROFILE);
    if (!(original instanceof String source) || !(profile instanceof String role)) {
      return Optional.empty();
    }
    String assetKey = "!rendition-asset:" + event.getSubject();
    if (!accepts(event, events.get(assetKey))) {
      return Optional.empty();
    }

    CloudEvent reference = CloudEventUtils.eventCopyWithoutData(event).build();
    events.put(assetKey, reference);
    sources.register(source, reference);
    updateProfile(source, role, reference);
    return Optional.of(source);
  }

  Optional<String> resolve(String source, String profile) {
    return Optional.ofNullable(events.get(key(source, profile)))
        .filter(event -> Asset.TYPE_PUBLISHED.equals(event.getType()))
        .filter(event -> sources.isActive(source, profile, event))
        .map(event -> getSubjectWithoutNamespace(event.getSubject()));
  }

  private void updateProfile(String source, String role, CloudEvent event) {
    String key = key(source, role);
    CloudEvent current = events.get(key);
    if (accepts(event, current) && affectsCurrentUrl(event, current)) {
      events.put(key, event);
    }
  }

  private static boolean affectsCurrentUrl(CloudEvent event, CloudEvent current) {
    return current == null || !Asset.TYPE_UNPUBLISHED.equals(event.getType())
        || Objects.equals(current.getSubject(), event.getSubject());
  }

  private static boolean accepts(CloudEvent event, CloudEvent previous) {
    return RenditionEventOrder.accepts(event, previous, Asset.TYPE_UNPUBLISHED);
  }

  private static String key(String source, String profile) {
    return profile + ":" + source;
  }
}
