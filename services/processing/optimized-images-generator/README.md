# Optimized Images Generator

This service performs image optimization, by generating a webp version for each incoming image.
The paths and extensions of image files that should be optimized are configurable, as well as the optimization algorithm settings.
Asset metadata are transferred to optimized versions.

## Configuration

`streamx.blueprints.optimized-images-generator.processed-image-path-pattern` - a Regular Expression
describing pattern for images that should be optimized. The pattern is applied to paths of incoming files.
The path is received in Subject field of incoming CloudEvent.
The pattern may contain parent directories and file name, or just the file name.

Note: Only files with a non-empty name and a non-empty extension (separated by a dot) will be processed.

Example value of the configuration property:
`/generated/.*(png|gif|jpg|jpeg)$`

The above pattern matches all files that have:
 - path starting with `/generated/`
 - any base name of file (and any intermediate directories)
 - a standard extension for image files.

Note: the pattern is case-insensitive.

`streamx.blueprints.optimized-images-generator.optimized-image-file-name-suffix` - a suffix that will be added
to names of optimized images.

Default value:
`-optimized`

The above setting will result in generating file name for the optimized image as `image-optimized.webp`, if the input image file is named `image.png`.

The below configuration options refer to the cwebp library, used by optimized-images-generator internally.
Please refer to Webp for documentation about the below webp-related parameters and their meaning:
[Official cwebp documentation](https://developers.google.com/speed/webp/docs/cwebp)

`streamx.blueprints.optimized-images-generator.webp-conversion-speed` - how fast the cwebp image generation should be.
`cwebp` parameter equivalent: `-z`
Default value: `6`

`streamx.blueprints.optimized-images-generator.webp-conversion-quality` - specifies the compression factor while generating cwebp images.
`cwebp` parameter equivalent: `-q`
Default value: `75`

`streamx.blueprints.optimized-images-generator.webp-conversion-method` - specifies the compression method to use.
`cwebp` parameter equivalent: `-m`
Default value: `4`

`streamx.blueprints.optimized-images-generator.webp-conversion-lossless` - should the conversion of images to Webp images be loseless.
`cwebp` parameter equivalent: `-lossless`
Default value: `false`.

`streamx.blueprints.optimized-images-generator.webp-conversion-no-alpha` - should alpha channel be removed.
`cwebp` parameter equivalent: `-noalpha`
Default value: `false`.

Example for a mesh config injected via `environmentFrom`. For a directly loaded Quarkus
properties file, use `webp-conversion.speed`, `webp-conversion.quality`,
`webp-conversion.method`, `webp-conversion.lossless`, and `webp-conversion.no-alpha`
with the same prefix.

``` properties
streamx.blueprints.optimized-images-generator.processed-image-path-pattern=.*(png|gif|jpg|jpeg)$
streamx.blueprints.optimized-images-generator.optimized-image-file-name-suffix=-optimized
streamx.blueprints.optimized-images-generator.webp-conversion-speed=6
streamx.blueprints.optimized-images-generator.webp-conversion-quality=75
streamx.blueprints.optimized-images-generator.webp-conversion-method=4
streamx.blueprints.optimized-images-generator.webp-conversion-lossless=false
streamx.blueprints.optimized-images-generator.webp-conversion-no-alpha=false
```

### Channels

Incoming channels:

- `incoming-assets`

Outgoing channels:

- `optimized-assets`

### Example environment variables config

```
MP_MESSAGING_INCOMING_INCOMING-ASSETS_REF: "persistent://streamx/inbox.assets"
MP_MESSAGING_OUTGOING_OPTIMIZED-ASSETS_REF: "persistent://streamx/relay.optimized-assets"
STREAMX_BLUEPRINTS_OPTIMIZED_IMAGES_GENERATOR_PROCESSED_IMAGE_PATH_PATTERN: ".*(png|gif|jpg|jpeg)$"
STREAMX_BLUEPRINTS_OPTIMIZED_IMAGES_GENERATOR_OPTIMIZED_IMAGE_FILE_NAME-SUFFIX: "-optimized"
STREAMX_BLUEPRINTS_OPTIMIZED_IMAGES_GENERATOR_WEBP_CONVERSION_SPEED: "6"
STREAMX_BLUEPRINTS_OPTIMIZED_IMAGES_GENERATOR_WEBP_CONVERSION_QUALITY: "75"
STREAMX_BLUEPRINTS_OPTIMIZED_IMAGES_GENERATOR_WEBP_CONVERSION_METHOD: "4"
STREAMX_BLUEPRINTS_OPTIMIZED_IMAGES_GENERATOR_WEBP_CONVERSION_LOSSLESS: "false"
STREAMX_BLUEPRINTS_OPTIMIZED_IMAGES_GENERATOR_WEBP_CONVERSION_NO_ALPHA: "false"
```

## Optional image renditions

Renditions use the incoming asset bytes. The generator decodes the image once, writes the
existing `-optimized.webp` asset for the existing page rewriters, and publishes each named
rendition as an ordinary asset on `delivery-assets`. Rendition publish and unpublish
events carry the `renditionsource` and `renditionprofile` extensions for the Local
References Rewriter. Publish events also declare the active profile names. Unpublishes
derived from source-image removal mark that source as unpublished, so the rewriter can
stop selecting profiles that are no longer configured. There is no additional download
per profile.

```properties
streamx.blueprints.optimized-images-generator.renditions.enabled=true
streamx.blueprints.optimized-images-generator.renditions.keep-original=false
streamx.blueprints.optimized-images-generator.renditions.path-pattern=/media/catalog/product/.*
streamx.blueprints.optimized-images-generator.renditions.profiles[0].name=thumbnail
streamx.blueprints.optimized-images-generator.renditions.profiles[0].width=160
streamx.blueprints.optimized-images-generator.renditions.profiles[0].format=webp
streamx.blueprints.optimized-images-generator.renditions.profiles[0].quality=75
```

The optional path pattern is matched against the source asset subject without its namespace.
Matching assets must also match `processed-image-path-pattern`. Use successive profile indices
for multiple outputs. Names must be unique, lowercase and URL-safe. Widths from 1 to 16383 and
qualities from 0 to 100 are supported. WebP is the supported format. Width is a ceiling and the
aspect ratio is preserved. The encoder settings for named renditions are independent of the
legacy WebP settings.

Renditions are disabled by default. Existing pipelines can keep their current channels and still
receive the same legacy output. Route `delivery-assets` to the asset sink when enabling
renditions. The generator forwards originals by default in rendition mode. For matching images,
`keep-original` controls forwarding and defaults to false. When a mesh already relays the
originals separately, set `forward-originals=false` to keep that relay as the sole publisher of
originals. A mesh that routes originals through the optimizer can set `forward-originals=true`
to continue forwarding them when rendition generation is disabled.

The optimizer appends `-{name}-{width}-q{quality}.webp` to the complete incoming asset
subject. For example, `/images/chair.jpg` produces `/images/chair.jpg-thumbnail-160-q75.webp`.
The original directory, extension and namespace remain part of the subject. That keeps
renditions of `chair.jpg` and `chair.png` distinct. Changing a profile's width or quality
creates a new address. Updating the source bytes with the same profile settings writes to
the same address. Profiles with identical effective widths and encoding settings reuse
the encoded bytes within an operation.

Use unique input asset subjects. The optimizer works with the keys it receives from the
existing publishing and external URL rewriting pipelines.

An explicit asset unpublish removes the current configured renditions and its legacy optimized
asset. Product unpublish and gallery replacement do not prove asset ownership. They do not delete
shared files. Earlier profile outputs and originals from an existing deployment are retained.
After changing profiles, replay original asset events or restart the downloader to clear its
in-memory conditional GET state and republish the source records. Restarting just the optimizer
does not request new downloads. Partial encoding errors are logged per rendition and the valid
outputs can still publish. If a failed output already exists, its previous image remains
available until a successful replay replaces it.
