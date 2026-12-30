# Image Renditions Generator

This service reads source assets, resizes matching images, and publishes one PNG
asset per configured width. Connect the output to the existing Optimized Images
Generator. Only the optimizer's WebP outputs need to be sent to asset delivery.

```properties
streamx.blueprints.image-renditions-generator.path-pattern=(?i)/media/catalog/product/.+[.](?:jpe?g|png|gif)
streamx.blueprints.image-renditions-generator.widths.thumbnail=160
streamx.blueprints.image-renditions-generator.widths.main=1200
```

Widths are pixel ceilings. Resizing preserves aspect ratio and transparency.
Each rendition has a stable input path based on the source path and profile name.
Publishing the source again updates its renditions. Unpublishing the source
unpublishes the renditions for all currently configured profiles.

Connect `incoming-assets` to the source assets and `rendition-assets` to the
optimizer's input. Keep the optimizer's original source channel connected when
the mesh also serves legacy WebP versions.
