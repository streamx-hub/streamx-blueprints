package com.streamx.blueprints.image.generator;

import com.streamx.blueprints.image.generator.configuration.Configuration.Profile;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

record RenditionProfile(String name, int width, Format format, int quality) {

  enum Format {
    WEBP
  }

  static List<RenditionProfile> validate(List<Profile> profiles) {
    if (profiles.isEmpty()) {
      throw new IllegalArgumentException("Enabled image renditions require at least one profile");
    }
    Set<String> names = new HashSet<>();
    return profiles.stream().map(profile -> fromProfile(profile, names)).toList();
  }

  private static RenditionProfile fromProfile(Profile profile, Set<String> names) {
    String name = profile.name();
    if (!name.matches("[a-z][a-z0-9-]{0,62}") || !names.add(name)) {
      throw new IllegalArgumentException("Invalid or duplicate rendition profile name: " + name);
    }
    validateRange(profile.width(), 1, 16383, "width", name);
    validateRange(profile.quality(), 0, 100, "quality", name);
    return new RenditionProfile(name, profile.width(),
        Format.valueOf(profile.format().toUpperCase(Locale.ROOT)), profile.quality());
  }

  private static void validateRange(int value, int min, int max, String field, String name) {
    if (value < min || value > max) {
      throw new IllegalArgumentException("Invalid rendition " + field + " for " + name);
    }
  }

  String fileName() {
    return name + "-" + width + "-q" + quality + "." + format.name().toLowerCase(Locale.ROOT);
  }
}
