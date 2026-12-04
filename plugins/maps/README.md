# Link AI Maps bundle and renderer

The user-facing feature remains **Link AI Maps** (link.ai.maps, kind maps). Its locale command dictionaries remain ordinary DATA packages and are installed through the shared dependency resolver.

The large MapLibre OpenGL native library is a separate signed internal runtime package:

- runtime.maplibre-android-opengl@13.8.0-link.1
- package_type: native_runtime
- ARM64 only; the package contains the pinned MapLibre 13.8.0 OpenGL renderer and its required native libraries, with no DEX/JAR entry point.
- The guarded Pro release workflow passes -PlinkExternalizeMapsRenderer=true, excludes the ARM64 libmaplibre.so, and downloads this package through the shared resumable plugin worker the first time Maps is opened. Local Pro builds keep MapLibre bundled by default. The package is visible in Plugins so its download can be paused, resumed or cancelled.
- Play variants keep libmaplibre.so inside the signed APK and must never download native code from this catalog. The Android Gradle variant packaging rule and download worker enforce this distribution boundary.

The Maps Java/API integration remains a small trusted host component in the APK. The large native renderer is the size-heavy payload being externalized; this avoids an unsafe attempt to dynamically load an Activity or arbitrary Java SDK classes from a plugin DEX.

Persian ASR and TTS remain shared Link speech capabilities, not private copies inside Maps. Link AI Maps preserves the user's selected Persian speech engines. English voice recognition and speech output use Android's English engines; Persian uses Link's selected offline ASR/TTS packages and must not silently fall back to Android's default voice.

Before publishing, .github/workflows/package-universal-plugins.yml builds the MapLibre runtime from the pinned Maven Central AAR, verifies its checksum and ELF dependencies, preserves the BSD-2-Clause license, and signs the resulting native runtime package. Publishing is manual-dispatch only and requires the configured Link runtime-signing secret. Source commits alone do not publish packages or update the public catalog.


## Editing Maps voice prompts and commands

The spoken prompts, on-screen hints and examples are DATA files shipped with each language dictionary. They are read by the Android host from the verified installed package; changing these files does not require an APK rebuild.

- Persian spoken prompts and screen hints: [voice-flow.json](https://github.com/Smart-Coder-Center/link-android-plugins/blob/main/plugins/maps-dictionary/maps.commands.fa/voice-flow.json)
- Persian command phrases: [commands.json](https://github.com/Smart-Coder-Center/link-android-plugins/blob/main/plugins/maps-dictionary/maps.commands.fa/commands.json)
- English spoken prompts and screen hints: [voice-flow.json](https://github.com/Smart-Coder-Center/link-android-plugins/blob/main/plugins/maps-dictionary/maps.commands.en/voice-flow.json)
- English command phrases: [commands.json](https://github.com/Smart-Coder-Center/link-android-plugins/blob/main/plugins/maps-dictionary/maps.commands.en/commands.json)

Keep the JSON schema and command IDs intact when editing. Each prompt has a `spoken` string, a visible `hint`, and an `examples` array. The publisher validates both locales and includes every JSON file in the corresponding signed DATA archive. Dictionary changes require a version bump because published plugin versions are immutable.

- Manual-origin prompts (`origin_not_reached`, `origin_reached`) explain that live turn-by-turn guidance waits until GPS is within 150 m of the chosen origin; the route calculation never silently substitutes the device's current location.

## Traffic calculation model

The unified `link.ai.maps` DATA package also contains `traffic-calculation.json`. The trusted Android host evaluates route-step geometry, provider step distance/duration, road-name class, maneuver density and device-local time. The DATA file controls the calculation weights, expected road speeds, road-class factors, rush-hour windows, local weekend days, severity thresholds, segment length and marker spacing.

This is a deterministic route estimate, not a live traffic feed. The selected route remains blue; orange and red overlays mark segments whose calculated scores cross the configured thresholds. Updating these model parameters is a normal Maps DATA-package update and does not require an APK update. Changes to the evaluator's executable algorithm still require a reviewed Android host release; DATA packages intentionally do not contain executable code.


## Destination-first voice confirmation

When Link Maps opens, the localized welcome prompt asks the user to announce a destination and starts voice capture after the prompt. The Android host corrects the recognized phrase with the installed Maps dictionary and displays the final corrected destination in a highlighted confirmation card. It then reads the destination aloud and immediately starts a second capture. Saying **«دوباره»** (or **again/repeat** in English) restarts destination recognition; otherwise the last corrected destination is searched. The spoken prompt and welcome wording are editable in the Persian and English `voice-flow.json` files. The confirmation card and capture state machine remain trusted Android host UI/logic.
