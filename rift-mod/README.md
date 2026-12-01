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

This folder is a complete Fabric Loom project with its own `build.gradle`, `settings.gradle`, and `gradle.properties`. Build it with Java 25 and Gradle 9.8 using `gradle assemble`. The resulting JAR declares only Fabric Loader, Minecraft, and Fabric API dependencies.
