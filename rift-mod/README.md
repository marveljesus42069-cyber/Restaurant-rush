# RIFT — standalone Fabric PvP bot mod

RIFT is a standalone Fabric mod. It has no runtime dependency on Mythlings and no ChatGPT companion component.

## Commands

- `/rift summon`
- `/rift mode auto|sword|axe|mace|crystal|cart|spear`
- `/rift status`
- `/rift lab` — shows live tournament progress and the current leader for each mode
- `/rift dismiss`

## Strategy tournament

Each mode has 50 deterministic parameter genomes. When RIFT starts a real opponent encounter in a mode, it trials the current candidate for three encounters. It scores the encounter using observed damage dealt, damage received, survival time, and whether the opponent was defeated. After the 50 candidates have been tried, RIFT uses that mode's highest-scoring candidate. AUTO blends its own learned candidate with the strongest specialist profile for the current matchup.

The tournament reports live measured encounters; it does not fabricate simulated win rates. Tournament scores currently live in server memory and reset when the server restarts.

## Build

The GitHub Actions workflow builds the source in this folder as its own mod JAR. The build reuses the repository's verified Fabric Loom version configuration, but compiles only `rift-mod/src`. The resulting JAR declares only Fabric Loader, Minecraft, and Fabric API dependencies.
