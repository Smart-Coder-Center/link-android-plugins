# Link Falling Blocks data pack

- Plugin ID: `game.falling-blocks`
- Package type: `data` only; no executable code, scripts, DEX, JAR or native libraries
- Version: `1.0.0`
- Content: 100 progressive stages, score/line goals, speed tiers, star thresholds, coin/XP rewards and daily mission templates
- Runtime: the trusted Android game engine and renderer are part of the signed Link APK
- Connectivity: fully offline; no API, backend, account sync or analytics calls
- Progress: local app-private storage; XP and coins are shared across Link games

The game uses a small Android Canvas renderer and a dependency-free Java rules engine. Do not add a game framework, external rendering SDK, or executable payload to this package.

The universal plugin publisher is manual-dispatch. The source package is not downloadable until that workflow publishes its immutable archive and updates the catalog. Never invent an archive URL, size or SHA-256 value.
