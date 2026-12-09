# Configuration

## Active configuration

AirMap reads `configuration.yaml` and related YAML files from the platform data
folder. Existing legacy `.txt` configuration files remain supported. Consult the
bundled [Paper](../paper/src/main/resources/configuration.yaml) or
[Fabric](../fabric/src/main/resources/configuration.yaml) template for defaults.

See [world identity and storage](STORAGE.md), [render performance](PERFORMANCE.md)
and [web server configuration](WEBSERVER.md) for fork-specific settings.

## Default configuration reference

AirMap also writes `configuration.default.yaml` in its data folder as a comparison
reference for the installed Paper or Fabric build. It includes the build version
and is updated at startup only when its contents change. This file is not loaded
as configuration and should not be edited. Existing `configuration.yaml` or legacy
`configuration.txt` settings remain untouched; compare them with the reference to
find new options.

## Minecraft client download permission

AirMap uses Minecraft client resources for vanilla models and textures.
New installations contain
`accept-minecraft-client-download: false`; setting it to `true` permits
AirMap to download the resources required by this build from the official
Mojang/Microsoft source. Existing configuration files are not
automatically extended with new options, so operators upgrading an older
installation must explicitly add the key when a download is needed. A
missing key means that download permission has not been granted. A matching
local client resource that passes the existing validation is reused
regardless of this setting. When the required resources are missing and no
download permission has been granted, AirMap reports the reason and disables
itself instead of starting with incomplete models and textures.

See [rendering](RENDERING.md) for model loading and caching.
