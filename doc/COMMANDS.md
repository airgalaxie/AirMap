# Commands and permissions

`/airmap ...` and `/dynmap ...` use the same command implementation,
including subcommands, arguments, permissions, and completion. The
existing [upstream Dynmap®
documentation](https://github.com/webbukkit/dynmap/wiki) therefore
currently applies to AirMap's shared command interface; it is Dynmap®
documentation, not AirMap support documentation.

## Version information

`/airmap version` and `/dynmap version` show the AirMap version, build,
revision and implementation versions. The line `Dynmap compatibility API ce-3.10.0`
identifies the [Dynmap Community Edition release tag](BUILD.md#dynmap-community-edition-versions)
configured for this build.

## AirMap runtime performance commands

These commands are AirMap extensions implemented in the shared Core.

| Command | Meaning and example |
|:--|:--|
| `/airmap performance status` | Show latest TPS (or unknown/stale after 15 seconds), protection stage, controller mode, admitted workers, shared ceiling, current worker budget, TPS thresholds, pauses and runtime overrides. |
| `/airmap performance tps <slow> <critical>` | Temporarily change TPS protection, e.g. `/airmap performance tps 18 12`. Requires finite numbers with `0 < critical < slow <= 19.5`. |
| `/airmap performance parallelrendercnt <count>` | Temporarily change the shared full/update worker ceiling, e.g. `/airmap performance parallelrendercnt 4`. Accepts integers from 1 through the processor count available to the JVM. |
| `/airmap performance reset` | Remove **all** runtime overrides and restore the startup configuration behavior, including the configured worker ceiling and original TPS policy. |

All four commands require `dynmap.performance` (operators by default); the
server console is supported and omits the leading `/`. Fabric's optional
`permissions.yml` uses the unprefixed name `performance`, like its other
permissions. Invalid values and changes during shutdown are rejected without
replacing valid settings. Status remains available during shutdown. No command
writes configuration files. Overrides last until reset or renderer/server
restart. Reset uses the configuration loaded at startup; it does not reread an
edited file or discard fullrender progress or learned capacity unnecessarily.

Run the commands on the rendering backend or its console. A Core whose
renderer failed initialization reports that the commands are unavailable.
See [architecture](ARCHITECTURE.md) for adapter scope and
[performance](PERFORMANCE.md) for protection stages and how overrides interact
with controller modes.
