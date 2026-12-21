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

## Map tile formats

Paper and Fabric ship with `image-format: webp-q80` in `configuration.yaml`.
Maps with `image-format: default` or no map-specific setting inherit this value.
An explicit format on a map takes precedence. If the global key is missing,
the core uses PNG.

To use lossless PNG for all maps that inherit the global format, set

```yaml
image-format: png
```

| Setting | Compression | Transparency |
| --- | --- | --- |
| `png` | Lossless | Yes |
| `webp-l` | Lossless WebP | Yes |
| `webp` or `webp-q85` | Lossy WebP, quality 85 | Yes |
| `jpg` or `jpg-q85` | Lossy JPEG, quality 85 | No |

Both `webp-q` and `jpg-q` accept the suffixes `75`, `80`, `85`, `90`, `95`
and `100`. Even `webp-q100` uses lossy compression. Choose `webp-l` for
lossless WebP. Use PNG if the RGB values of fully transparent pixels must
also survive a round trip.

### Optional Linux libraries

AirMap uses Java's Foreign Function & Memory API (FFM) to access system
libraries directly in memory. Install the packages in the environment where
the server JVM runs, including inside the container if applicable. AirMap
does not install these libraries.

| Purpose | System library or tools | Debian 13 package |
| --- | --- | --- |
| PNG tile encoding on 64-bit Linux | `libdeflate.so.0` | [libdeflate0](https://packages.debian.org/trixie/libdeflate0) |
| WebP encoding and decoding on little-endian 64-bit Linux | `libwebp.so.7` | [libwebp7](https://packages.debian.org/trixie/libwebp7) |
| Optional external WebP fallback | `cwebp` and `dwebp` | [webp](https://packages.debian.org/trixie/webp) |

For example, to enable both native codecs on Debian 13, run

```sh
sudo apt install libdeflate0 libwebp7
```

The JVM may warn about native access. If it denies access, a library is
missing, or the codec fails its initial check, AirMap uses the fallback
for that format.

- **PNG** uses libdeflate level 6 for supported map and zoom tiles. Opaque
  tiles use RGB. Tiles with any transparency keep RGBA. Java ImageIO handles
  PNG decoding and fallback encoding, including individual encoding failures.
- **WebP** falls back to the external tools. Both must be executable on
  `PATH` or configured with `cwebpPath` and `dwebpPath`. If neither WebP
  backend is available when maps load, AirMap selects PNG for those maps.
- **JPEG** uses Java ImageIO without either native codec.

### Verify native codec selection

Look for the relevant message in the server log when AirMap first uses the
codec. The PNG check runs when a PNG map tile needs encoding, which can be
later than server startup.

```text
PNG tiles: native libdeflate.so.0 level 6 ready (FFM)
WebP: native libwebp.so.7 encoder and decoder ready (FFM)
```

The web client reports the output format. Only the server log identifies
which native codec passed its check.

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
