package com.streamx.blueprints.image.renditions;

import io.smallrye.config.ConfigMapping;
import java.util.Map;

@ConfigMapping(prefix = "streamx.blueprints.image-renditions-generator")
public interface Configuration {

  String pathPattern();

  Map<String, Integer> widths();
}
