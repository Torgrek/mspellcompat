# Development dependencies

These artifacts are used for local development/testing. At runtime, only Minecraft and NeoForge are required by MSpell Compatibility Suite; all listed gameplay mods are optional.
| Mod                         | Version used                           | Modrinth page                                        | Gradle coordinate                  |
|-----------------------------|----------------------------------------|------------------------------------------------------|------------------------------------|
| Flowing Fluids              | 1.0.8 for 1.21.1 NeoForge (optional at runtime) | https://modrinth.com/mod/flowing-fluids              | `maven.modrinth:s1I3BT95:ZdzeTitC` |
| Simple Clouds               | 0.7.3+1.21.1                           | https://modrinth.com/mod/simple-clouds               | `maven.modrinth:LtZfKhel:qpinHX2C` |
| Legendary Survival Overhaul | 2.4.7.2                                | https://modrinth.com/mod/legendary-survival-overhaul | `maven.modrinth:TQr3t8Sb:AZzEduN3` |
| Modular Backpacks           | 0.2.12                                 | https://modrinth.com/mod/modular-backpacks           | `maven.modrinth:jtYm4JYX:7YwXrzdD` |
| Burnt Basic                 | 1.10.5.3 for Minecraft 1.21.1 NeoForge | https://modrinth.com/mod/burnt-basic                 | `maven.modrinth:aclfPzta:oWQQludc` |
| Cloth Config                | 15.0.166 NeoForge                      | https://modrinth.com/mod/cloth-config                | `maven.modrinth:9s6osm5g:hKRoaPL6` |
| Create                      | 6.0.10 for 1.21.1                      | https://modrinth.com/mod/create                      | `maven.modrinth:LNytGWDc:UjX6dr61` |
| Create Aeronautics          | 1.3.3 for 1.21.1                       | https://modrinth.com/mod/create-aeronautics          | `maven.modrinth:oWaK0Q19:demX2roU` |
| Sable                       | 2.0.7 for 1.21.1 NeoForge              | https://modrinth.com/mod/sable                       | `maven.modrinth:T9PomCSv:vmXpTRHT` |
| Sable Beyond                | 0.5.0 for 1.21.1 NeoForge              | https://modrinth.com/mod/sable_beyond                | `maven.modrinth:PrW3B4fH:BWQxgVOj` |
| Tree Physics                | 2.4 for 1.21.1 NeoForge                | https://modrinth.com/mod/tree-physics                | `maven.modrinth:AlVH5pr8:nRQrvQIW` |
| Sable: Destructive          | 2.2.0 for 1.21.1 NeoForge | https://modrinth.com/mod/sable-destructive | `maven.modrinth:s8kSCCgD:OdjEhksA` |

## Optional C2ME OpenCL / Lithostitched target

| Mod | Target version for this candidate | Role | Gradle dependency |
|---|---|---|---|
| C2ME OpenCL Acceleration Module | `0.4.0-alpha.0.124+1.21.1` (NeoForge) | Optional runtime integration; not linked at compile time | — |
| Lithostitched | `1.8.1-neoforge-21.1` | Optional runtime integration; not linked at compile time | — |

These versions identify the environment for which the experimental emitter was prepared; they are not added as hard dependencies by this project. See `docs/C2ME-OpenCL-FastNoise.md` for scope and test requirements.

- Biolith 3.0.14 (optional compileOnly/localRuntime API for the Biolith performance Mixin): https://modrinth.com/mod/biolith/version/EAjbdreT


## Optional Quark predicate fast path

| Mod | Target version for this candidate | Role | Gradle dependency |
|---|---|---|---|
| Quark | `4.1-491` (NeoForge, Minecraft 1.21.1) | Optional runtime Mixin optimizing the configured big-stone replacement predicate; not linked at compile time | — |

This integration is version-gated and does not add Quark as a hard or development dependency.
