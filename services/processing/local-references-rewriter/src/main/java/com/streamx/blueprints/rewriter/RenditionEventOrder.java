package com.streamx.blueprints.rewriter;

import io.cloudevents.CloudEvent;
import java.time.OffsetDateTime;

final class RenditionEventOrder {

  private RenditionEventOrder() {
    // no instances
  }

  static int compare(CloudEvent event, CloudEvent previous) {
    OffsetDateTime timestamp = event.getTime();
    OffsetDateTime previousTimestamp = previous.getTime();
    if (timestamp == null || previousTimestamp == null) {
      return 0;
    }
    return timestamp.toInstant().compareTo(previousTimestamp.toInstant());
  }

  static boolean accepts(CloudEvent event, CloudEvent previous, String unpublishType) {
    if (previous == null) {
      return true;
    }
    int order = compare(event, previous);
    return order > 0 || (order == 0 && !supersedesUnpublish(event, previous, unpublishType));
  }

  private static boolean supersedesUnpublish(CloudEvent event, CloudEvent previous,
      String unpublishType) {
    return unpublishType.equals(previous.getType()) && !unpublishType.equals(event.getType());
  }
}
