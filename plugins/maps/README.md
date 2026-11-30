# Link AI Maps bundle

The single user-facing plugin is `link.ai.maps` (kind `maps`). Its source package is `plugins/maps/link.ai.maps/`.

The parent package is intentionally data-only. Its `bundle.json` describes the two locale dictionaries and its catalog dependency list pins:

- `maps.commands.fa@1.0.0`
- `maps.commands.en@1.0.0`

The Link plugin manager exposes the parent item only. The dictionary packages remain separate immutable ZIP releases so they can be versioned independently, but they are hidden as child dependencies in the user-facing plugin list.

Selecting **Download Link AI Maps** resolves the parent dependency graph through Link's existing plugin download worker and dependency coordinator. The missing parent and dictionary packages are prepared in dependency-first order and activated in one installation transaction. Already installed exact versions are skipped.

Persian ASR and TTS are shared Link speech capabilities, not private copies inside the Maps bundle. Link AI Maps preserves the user's selected speech engines and installs a compatible shared engine only when needed at Maps activation.

Before packaging, `.github/workflows/package-universal-plugins.yml` runs `tools/validate_maps_bundle.py` to check the parent dependency graph, both locale manifests, the shared command contract, the 12 × 10 phrase structure, and the data-only boundary. The packaging workflow is manual-dispatch only. Publishing the parent and child immutable ZIP releases and updating the public catalog requires an explicitly authorized workflow run; source commits alone do not publish packages.
