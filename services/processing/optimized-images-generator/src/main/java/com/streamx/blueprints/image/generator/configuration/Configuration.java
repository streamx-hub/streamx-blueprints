package com.streamx.blueprints.image.generator.configuration;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;
import java.util.List;
import java.util.Optional;

@ConfigMapping(prefix = "streamx.blueprints.optimized-images-generator")
public interface Configuration {

  String processedImagePathPattern();

  @WithDefault("-optimized")
  String optimizedImageFileNameSuffix();

  WebpConversion webpConversion();

  Optional<Boolean> forwardOriginals();

  Renditions renditions();

  interface Renditions {

    @WithDefault("false")
    boolean enabled();

    @WithDefault("false")
    boolean keepOriginal();

    @WithDefault(".*")
    String pathPattern();

    Optional<List<Profile>> profiles();
  }

  interface Profile {

    String name();

    int width();

    String format();

    int quality();
  }

  interface WebpConversion {

    @WithDefault("6")
    int speed();

    @WithDefault("75")
    int quality();

    @WithDefault("4")
    int method();

    @WithDefault("false")
    boolean lossless();

    @WithDefault("false")
    boolean noAlpha();
  }
}
