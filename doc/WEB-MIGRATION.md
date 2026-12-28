# Web migration and customization

## Managed upgrade

With `update-webpath-files: true`, AirMap installs its bundled `index.html`
in the configured `webpath` after extracting the versioned module tree.
See [serving web assets](WEBSERVER.md#serving-web-assets) for caching and MIME
requirements.

On the first managed web upgrade, AirMap renames the entire previous
`js/` directory to `old_js/` and installs the new module tree in a fresh
`js/` directory. If a backup already exists, AirMap uses the next free
name, such as `old_js.1/`. The server log records the backup path. AirMap
keeps these directories and skips the rename on subsequent starts.
Restore any local client components you still use from the backup to
`js/` after adapting them to the module interface below.

On subsequent managed upgrades, AirMap recognizes both the former
`js/system-<64 hexadecimal digits>/` directories and the new
[clean and dirty build directories](WEB.md#module-architecture).
It keeps the active directory and backs up retired files from matching
directories containing a regular `main.js` under `web-backups/retired/js/`.
Keep custom scripts outside these reserved directories. For manual deployments,
publish the new directory before replacing `index.html` and update any proxy
rules that require a 64-digit hash.

Replaced HTML and retired system assets are saved under `web-backups/` in
the AirMap data directory. When the backup location would be inside the web root,
AirMap uses a sibling directory outside the web root. Move custom styles
from an old HTML entry to `css/override.css`, which AirMap loads and preserves.
The generated `standalone/config.js` still receives URL settings from
`configuration.yaml`.

## Custom components

Custom client components retain their `js/<type>.js` location and
configuration type. They now export a default class with a
`constructor(dynmap, configuration)`. For example:

```js
export default class ExampleComponent {
    constructor(dynmap, configuration) {
        this.dynmap = dynmap;
        this.configuration = configuration;
    }
}
```

Components use
`dynmap.addEventListener(name, handler)` and read the payload from
`event.detail`. The built-in `airmap:created` event on `document` exposes
the newly constructed map client through `event.detail`.

## Manual deployment

When automatic updates are disabled, deploy the complete bundled web tree
and managed entry together. Preserve `css/override.css`, your custom modules,
and the generated `standalone/config.js` for the destination installation.
For external hosting, see [live-data URLs](WEBSERVER.md#external-live-data-urls).
