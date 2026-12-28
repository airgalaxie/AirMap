# Web server deployment

## Serving web assets

The bundled Paper and Fabric configuration enables the internal static
web server with `disable-webserver: false`. Use the internal server to serve
the configured `webpath`, or serve that directory with an external server
such as Nginx or Apache.

Serve `.js` as JavaScript, including when hosting under a URL prefix.
On external servers and reverse proxies, revalidate `index.html` and
`standalone/config.js`. Cache each [versioned JS directory](WEB.md#module-architecture)
independently. Allow dots and hyphens in directory names when configuring
proxy routes. Keep the `?_=` query value in CSS cache keys because it carries
the same build identifier. See [web migration](WEB-MIGRATION.md) for upgrade and
customization instructions.

## External live-data URLs

This fork keeps the existing Dynmap-style external web server workflow
intact. The generated web UI reads live data through the URLs written to
`standalone/config.js`. By default, those URLs point to the generated
standalone JSON files:

```yaml
url:
    # configuration: "standalone/dynmap_config.json?_={timestamp}"
    # update: "standalone/dynmap_{world}.json?_={timestamp}"
```

Existing configuration remains supported, but deployments that directly
reference historical world-derived filenames or tile directories must
account for the [storage-ID migration](STORAGE.md#world-identity-and-file-tree-migration). Advanced deployments that route
live data through a reverse proxy or another endpoint can override these
URLs in `configuration.yaml`:

```yaml
url:
    configuration: "up/configuration"
    update: "up/world/{world}/{timestamp}"
```

This is the supported compatibility path for custom routing. The project
should not require users to rebuild a working Nginx, Apache, or CDN
setup just to follow the fork. If a deployment serves the web UI from
one machine while the backend writes live JSON over NFS or another
shared filesystem, short-lived `404` responses for live JSON usually
indicate infrastructure timing or cache visibility issues. In that case,
prefer local filesystem/NFS/Nginx tuning or URL overrides over changing
the global project defaults.

In generated live-data URLs, `{world}` is a transport placeholder
supplied by AirMap. External rules should pass it through unchanged and
must not assume that it is the public canonical registry ID.

## Internal storage endpoints

The internal Java webserver still serves normal web assets directly from
`webpath`. For SQL-style storage, it also exposes optional
storage-backed endpoints so users can run MySQL/MariaDB without an
external PHP webserver and without exporting duplicate tile files.

This is a deliberate fork-level change from original Dynmap and is
controlled by:

```yaml
webserver-storage-endpoints: true
```

When the internal webserver is enabled and the storage default URLs
would otherwise point at `standalone/*.php`, `standalone/config.js` is
generated with Java-backed routes:

```yaml
configuration: "up/configuration"
update: "up/world/{world}/{timestamp}"
tiles: "storage/tiles/"
markers: "storage/markers/"
```

Those endpoints read through the existing `MapStorage` API:

-   live configuration and world updates from standalone storage
-   map tiles from storage by world and tile URI
-   marker JSON, marker icons, and player faces from storage

When the internal server is disabled, AirMap uses the backend defaults or
explicit `url:` overrides. Other explicit overrides also take precedence
with the internal server enabled. The exception is a recognized bundled
PHP override when internal storage routing is active for that URL. AirMap
logs that case and uses the equivalent Java route.

## External PHP SQL endpoints

The bundled MySQL standalone PHP endpoints are kept for external
Apache/Nginx/PHP deployments. MariaDB storage uses the same
MySQL-compatible endpoint names and request parameters:

```text
standalone/MySQL_configuration.php
standalone/MySQL_update.php?world={world}&ts={timestamp}
standalone/MySQL_tiles.php?tile=
standalone/MySQL_markers.php?marker=
```

The PHP code uses modern PHP conventions with strict types, `__DIR__`
includes, typed helper functions, `http_response_code`, consistent JSON
error responses for JSON endpoints, prepared statements, `utf8mb4`, and
path validation.

### MySQL and MariaDB credentials

AirMap writes plaintext PHP variables to `<webpath>/standalone/.MySQL_config.php`.
It replaces the file atomically and then removes the former `MySQL_config.php`.
The four MySQL endpoints include the hidden file locally. Direct PHP execution
returns 403. The internal HTTP server returns 404 for hidden paths and the
legacy credential file.

Before upgrading, install the HTTP rules below and configure group access.
If `update-webpath-files` is disabled or PHP runs from a separate copy, deploy
the matching MySQL PHP scripts with the upgrade. Include dotfiles when
synchronizing credentials. Reload PHP-FPM if OPcache timestamp checks are off.
Do not expose copies, backups or symlink aliases through the web server.

#### PHP-FPM on another host over NFS

On POSIX filesystems AirMap sets mode `0640` on each replacement. The Java
service owns the file. Give the PHP-FPM pool user membership in a dedicated
shared group. Set that group on the existing `standalone` directory and set
its setgid bit so new files inherit the group. For example, on the file server,
with Java running as `airmap` and the shared group named `airmap-web`:

```sh
chown airmap:airmap-web /srv/airmap/web/standalone
chmod 2750 /srv/airmap/web/standalone
```

Use matching numeric UID/GID mappings on both hosts or equivalent NFSv4
identity mapping. Java needs directory write and search access, including
rename and deletion. PHP-FPM needs search access through all parent directories
and read access to the file. Preserve access for the HTTP worker to public
assets without granting it credential access. Check export and ACL settings
and restart workers after group changes. On filesystems without POSIX mode
support, configure equivalent inherited ACLs. Verify file ownership and mode
after restart and check readability as the pool user on the PHP host.

#### External HTTP server

A leading dot alone does not prevent HTTP access. Apply the rules to every
virtual host serving AirMap, including aliases. Keep normal PHP handling
enabled for the endpoints. For Nginx, put these locations before the PHP
regex location and ensure no overriding prefix or exact location bypasses them:

```nginx
location ~* /\.?MySQL_config\.php(?:/|$) { return 403; }
location ~ /\. { return 403; }
```

For Apache 2.4, use the following in the AirMap virtual host:

```apache
<LocationMatch "(?i)/(?:\.|MySQL_config\.php(?:/|$))">
    Require all denied
</LocationMatch>
```

Scope the rules to AirMap if the virtual host also serves other applications
or ACME challenges. Validate and reload the server configuration. Confirm
that GET and HEAD for `standalone/.MySQL_config.php`, its `%2e` spelling and
`standalone/MySQL_config.php` return 403 or 404. Check that
`standalone/MySQL_configuration.php` returns the expected JSON for a populated
database. Rotate the database password if the old file was publicly accessible.

See [storage and JDBC](STORAGE.md#jdbc-drivers) for driver configuration.
