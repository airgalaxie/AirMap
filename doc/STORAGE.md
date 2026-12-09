# World identity and storage

## Backends

The Core includes file-tree, SQLite, MySQL, MariaDB and Microsoft SQL Server
storage. See [web server deployment](WEBSERVER.md) for serving data from these
backends.

## World identity and file-tree migration

World configuration uses canonical Minecraft registry IDs without a
leading slash, for example `minecraft:overworld`,
`minecraft:the_nether` and `minecraft:the_end`. Mod dimensions retain
their complete namespace and path.

Historical names such as `world`, `DIM-1` and `DIM1` are accepted as
compatibility aliases. Storage uses a separate, filesystem-safe ID;
integrations must not derive paths from `DynmapWorld#getName()` or depend
on the storage-ID encoding.

File-tree storage migrates a single unambiguous legacy world directory to
the storage-safe ID without overwriting existing data. If multiple legacy
directories match, AirMap reports the ambiguity and does not migrate them
automatically.

## JDBC Drivers

Database storage classes for MySQL and MariaDB are present. The
centrally selected MariaDB Connector/J is included as an extracted
driver resource. AirMap first checks whether the configured driver is
already available on the server classpath. Otherwise, configure
`storage/driver-jar` and optionally `storage/driver-class`; the same
mechanism can load a separately supplied MySQL Connector/J.

For driver placement and a configuration example, see the
[driver directory instructions](../DynmapCore/src/main/resources/extracted/drivers/README.md).
