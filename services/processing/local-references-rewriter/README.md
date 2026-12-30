# Local References Rewriter

This service accepts HTML pages and edits them to use optimized version of each image, when the images are available
on the `optimized-assets` channel.

The service sends the adjusted pages as well as non-adjusted pages to outgoing channel with the same name and metadata as the original page.
Therefore, StreamX mesh should not define any additional relaying feature for pages.

Note: if the incoming event for the page adjustment feature is not a Page Publish event,
it will be forwarded to the outgoing channel without processing.

## Configuration

`streamx.blueprints.local-references-rewriter.processed-page-path-pattern` - a Regular Expression
describing pattern for pages that should be adjusted to use optimized images instead of the original images.
The pattern is applied to paths of incoming pages. The path is received in the subject of incoming CloudEvent.

Example value of the configuration property:
`/generated/.*`

The above pattern matches all pages that have paths starting with `/generated/`.

Note: the pattern is case-insensitive.

Example:

``` properties
streamx.blueprints.local-references-rewriter.processed-page-path-pattern=.*
```

### Image references

Each `image-references.<name>` entry pairs a Jsoup CSS selector with the attribute containing
a single image URL. The built-in entry is `inline-image` (`img[src]`, `src`).

Add an entry with a new name to rewrite another attribute alongside the built-in entry.
For example, to enable Open Graph image rewriting:

```properties
streamx.blueprints.local-references-rewriter.image-references.open-graph-image.selector=meta[property=og:image][content]
streamx.blueprints.local-references-rewriter.image-references.open-graph-image.attribute=content
```

### Channels

Incoming channels:

- `incoming-pages`
- `optimized-assets`

Outgoing channels:

- `adjusted-pages`

### Example environment variables config

```
MP_MESSAGING_INCOMING_INCOMING-PAGES_REF: "persistent://streamx/inbox.pages"
MP_MESSAGING_OUTGOING_OPTIMIZED-ASSETS_REF: "persistent://streamx/relay.optimized-assets"
MP_MESSAGING_OUTGOING_ADJUSTED-PAGES_REF: "persistent://streamx/outbox.pages"
STREAMX_BLUEPRINTS_LOCAL_REFERENCES_REWRITER_PROCESSED_PAGE_PATH_PATTERN: ".*"
```


## Named image renditions

Set `streamx.blueprints.local-references-rewriter.rendition-references-enabled=true`
and route the optimizer's `delivery-assets` feed into `incoming-pages` alongside page events.
The rewriter takes the source, profile, and published URL from rendition asset events.
With renditions enabled, only rendition-tagged assets on the merged feed are consumed as
rendition updates. Other inbound events keep their existing forwarding behavior. Tagged pages
can declare:

```html
<img src="/images/photo.jpg"
     data-rendition-source="/images/photo.jpg"
     data-rendition-src="main"
     data-rendition-lightbox="lightbox">
```

The rewriter resolves `data-rendition-src` to `src`, `data-rendition-main` to
`data-main-src`, and `data-rendition-lightbox` to `data-lightbox-src`. It keeps the
most recent original page in the configured state backend and republishes dependent pages
when a named rendition arrives or is unpublished. Republishing or unpublishing a source
page updates its dependencies. The rewriter retains the latest page and asset versions so
late publications cannot undo newer unpublications. A source-image unpublication invalidates
all its rendition references, including profiles removed from the current configuration. Use a single stateful rewriter instance for this opt-in
workflow so page and asset events share the same state.

Page and asset sinks consume independent streams. Clients can fall back to the original
if a newly referenced image is still propagating to the edge. A refreshed page is visible
on the next page request.
