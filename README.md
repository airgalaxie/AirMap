<p align="center">
    <img src="images/AirMap-banner.webp" alt="AirMap Banner" />
</p>

# AirMap — based on Dynmap®

AirMap is an independent project based on the [Dynmap®
project](https://github.com/webbukkit/dynmap), incorporating work from
[JLyne's fork](https://github.com/JLyne/dynmap) and
[airgalaxie/dynmap-paper](https://github.com/airgalaxie/dynmap-paper).
Dynmap® is the original project and remains the foundation of AirMap.
AirMap shares a hardened Dynmap core between its Paper plugin and Fabric
mod.

AirMap provides a live browser map for Minecraft servers. It includes a
shared rendering core, Paper and Fabric adapters, file and SQL storage,
and a Leaflet web client.

## Documentation

| Guide | Covers |
| --- | --- |
| [Architecture](doc/ARCHITECTURE.md) | Core, APIs, adapters and differences from Dynmap |
| [Build](doc/BUILD.md) | Java, Gradle, version catalog and JARs |
| [Configuration](doc/CONFIGURATION.md) | YAML, [tile formats and native codecs](doc/CONFIGURATION.md#map-tile-formats), defaults and client download permission |
| [Rendering](doc/RENDERING.md) | Models, textures, rotations and render cache |
| [Performance](doc/PERFORMANCE.md) | Adaptive rendering, protection and profiles |
| [Commands](doc/COMMANDS.md) | Commands, permissions and Dynmap compatibility |
| [Storage](doc/STORAGE.md) | World identity, migration, SQL and JDBC |
| [Web client](doc/WEB.md) | Leaflet, ES modules and chat |
| [Web migration](doc/WEB-MIGRATION.md) | Upgrades, backups and custom components |
| [Web servers](doc/WEBSERVER.md) | Internal and external hosting, PHP and live data |

## Contributing and support

AirMap is independently maintained. Use the AirMap project's issue tracker
or support channels for this fork. AirMap has its own maintainers and is
unaffiliated with the Dynmap® project.

See [contributing](CONTRIBUTING.md) and the [project license](LICENSE).
