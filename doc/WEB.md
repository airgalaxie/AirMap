# Web client

## Module architecture

AirMap uses [vendored Leaflet](../DynmapCore/src/main/resources/extracted/web/js/vendor/leaflet/README.md)
and native ECMAScript modules. The upstream implementation and license are
bundled locally. The client uses browser APIs for DOM manipulation, events
and requests. The web tree contains no jQuery runtime dependency.

The managed `index.html` loads `main.js` and its relative imports from a
directory named for the AirMap product version and Git revision.

| Build | Example entry point |
| --- | --- |
| Clean | `js/system-2.6.2-e38e580/main.js` |
| Dirty | `js/system-2.6.2-e38e580-dirty-86828bce/main.js` |

For dirty builds, Gradle appends the first eight hexadecimal digits of a
SHA-256 fingerprint of the version inputs, JavaScript, CSS, HTML entry point
and standalone MySQL PHP scripts. This lets edits change the URL even when
the Git revision stays the same. Both adapters share the same naming scheme.

The entry point imports generated
`standalone/config.js` for the live-data and storage URLs, then initializes the
map and its configured components.

See [web migration](WEB-MIGRATION.md) for the managed entry and custom
components, and [web server deployment](WEBSERVER.md) for MIME types, caching
and external routing.

## Chat and login

The browser provides server-to-web message display. Browser-to-server chat
and web login are disabled. The web UI message
display remains enabled: `chat`, `chatbox`, and `chatballoon` client
components are still used for server-to-web messages, join/quit notices,
player chat display, and map chat balloons. Do not remove those
components when disabling browser chat input. Marker popups and labels
are handled separately by the marker component and marker JSON files.
