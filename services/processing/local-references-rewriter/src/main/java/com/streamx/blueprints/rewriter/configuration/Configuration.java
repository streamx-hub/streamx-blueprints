package com.streamx.blueprints.rewriter.configuration;

import io.smallrye.config.ConfigMapping;
import java.util.Map;

@ConfigMapping(prefix = "streamx.blueprints.local-references-rewriter")
public interface Configuration {

  String processedPagePathPattern();

  Map<String, ImageReference> imageReferences();

  interface ImageReference {

    String selector();

    String attribute();
  }

}
