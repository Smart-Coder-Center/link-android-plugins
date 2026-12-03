#!/usr/bin/env python3
"""Validate the source manifests and locale payloads for the unified Link AI Maps bundle."""
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PARENT_ID = "link.ai.maps"
MAPS_RUNTIME_ID = "runtime.maplibre-android-opengl"
DICTIONARY_VERSION = "1.0.3"
CHILDREN = {
    "maps.commands.fa": ("fa", "fa-IR"),
    "maps.commands.en": ("en", "en-US"),
}
FORBIDDEN_SUFFIXES = {
    ".apk", ".dex", ".jar", ".so", ".sh", ".bat", ".cmd", ".ps1",
    ".py", ".class", ".js", ".mjs", ".cjs", ".rb", ".pl", ".php",
    ".vbs", ".command", ".exe", ".com",
}


def read_json(path: Path):
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, UnicodeError, json.JSONDecodeError) as error:
        raise SystemExit(f"Invalid or unreadable JSON {path.relative_to(ROOT)}: {error}")


def require(condition: bool, message: str):
    if not condition:
        raise SystemExit(message)


parent_dir = ROOT / "plugins/maps/link.ai.maps"
parent = read_json(parent_dir / "plugin.json")
bundle = read_json(parent_dir / "bundle.json")
require(parent.get("id") == PARENT_ID, "Maps parent plugin ID is incorrect")
require(parent.get("kind") == "maps", "Maps parent kind must be 'maps'")
require(parent.get("package_type", "data") == "data", "Maps parent must be data-only")
parent_version = parent.get("version")
require(
    isinstance(parent_version, str)
    and len(parent_version.split(".")) == 3
    and all(part.isdigit() for part in parent_version.split(".")),
    "Maps parent version must be a semantic numeric x.y.z version",
)
require(parent.get("min_link_version") == "2.21.0", "Unexpected Maps minimum Link version")

expected_dependencies = [
    {"id": plugin_id, "version": DICTIONARY_VERSION, "package_type": "data"}
    for plugin_id in sorted(CHILDREN)
]
actual_dependencies = parent.get("dependencies")
require(
    isinstance(actual_dependencies, list)
    and sorted(actual_dependencies, key=lambda item: item.get("id", "")) == expected_dependencies,
    "Maps parent dependencies must be exactly the Persian and English dictionary DATA packages at 1.0.3",
)

require(bundle.get("schema_version") == 1, "Unsupported Maps bundle descriptor schema")
require(bundle.get("feature_id") == PARENT_ID, "Maps bundle feature_id does not match parent")
require(bundle.get("package_role") == "maps-data-bundle", "Unexpected Maps bundle package_role")
expected_components = [
    {"id": plugin_id, "version": DICTIONARY_VERSION, "language": language, "required": True}
    for plugin_id, (language, _locale) in sorted(CHILDREN.items())
]
actual_components = bundle.get("components")
require(
    isinstance(actual_components, list)
    and sorted(actual_components, key=lambda item: item.get("id", "")) == expected_components,
    "Maps bundle components must list both required locale dictionaries at 1.0.3",
)

runtime_dir = ROOT / "plugins/maps-runtime/runtime.maplibre-android-opengl"
runtime_manifest = read_json(runtime_dir / "plugin.json")
require(runtime_manifest.get("id") == MAPS_RUNTIME_ID, "Wrong MapLibre runtime ID")
require(runtime_manifest.get("kind") == "maps-runtime", "Wrong MapLibre runtime kind")
require(runtime_manifest.get("package_type") == "native_runtime",
        "MapLibre renderer must be a signed native_runtime package")
require(runtime_manifest.get("version") == "13.8.0-link.1", "Unexpected MapLibre runtime version")
require(runtime_manifest.get("min_link_version") == "2.21.0", "Unexpected MapLibre minimum Link version")
runtime_source = runtime_manifest.get("source") or {}
require(runtime_source.get("type") == "maplibre_android_opengl"
        and runtime_source.get("version") == "13.8.0",
        "MapLibre runtime must use the pinned OpenGL 13.8.0 source")
runtime = runtime_manifest.get("runtime") or {}
require(runtime.get("engine_id") == "maplibre-native-android-opengl"
        and runtime.get("engine_version") == "13.8.0",
        "MapLibre runtime engine metadata is incorrect")
require(runtime.get("abis") == ["arm64-v8a"]
        and runtime.get("load_order") == ["lib/arm64-v8a/libmaplibre.so"]
        and runtime.get("code_files") == [],
        "MapLibre runtime must declare only its ARM64 native renderer")
for path in runtime_dir.rglob("*"):
    if path.is_file():
        require(path.name in {"plugin.json", "LICENSE"},
                f"Unexpected checked-in MapLibre runtime payload: {path.relative_to(ROOT)}")

shared_ids = None
shared_contracts = {}
for plugin_id, (language, locale) in CHILDREN.items():
    directory = ROOT / "plugins/maps-dictionary" / plugin_id
    manifest = read_json(directory / "plugin.json")
    commands = read_json(directory / "commands.json")
    voice_flow = read_json(directory / "voice-flow.json")
    require(manifest.get("id") == plugin_id, f"Wrong manifest ID for {plugin_id}")
    require(manifest.get("kind") == "maps-dictionary", f"Wrong kind for {plugin_id}")
    require(manifest.get("package_type", "data") == "data", f"{plugin_id} must be data-only")
    require(manifest.get("language") == language, f"Wrong language in {plugin_id} manifest")
    require(manifest.get("version") == DICTIONARY_VERSION, f"Unexpected {plugin_id} version")
    require(commands.get("schema_version") == 1, f"Unsupported command schema in {plugin_id}")
    require(commands.get("locale") == locale, f"Wrong locale payload in {plugin_id}")
    require(voice_flow.get("schema_version") == 1 and voice_flow.get("locale") == locale,
            f"Wrong voice-flow schema or locale in {plugin_id}")
    prompts = voice_flow.get("prompts")
    required_prompts = {"welcome", "ask_destination", "destination_not_found", "destination_choices",
                        "route_choices", "route_confirmation", "gps_unavailable", "not_understood",
                        "cancelled", "retry", "navigation_started", "arrived", "cancel_active_navigation",
                        "origin_not_reached", "origin_reached"}
    require(isinstance(prompts, dict) and required_prompts.issubset(prompts),
            f"{plugin_id} is missing required voice prompts")
    for prompt_id, prompt in prompts.items():
        require(isinstance(prompt, dict) and all(isinstance(prompt.get(key), str) and prompt[key].strip()
                for key in ("spoken", "hint")) and isinstance(prompt.get("examples"), list)
                and prompt["examples"] and all(isinstance(value, str) and value.strip()
                for value in prompt["examples"]), f"Invalid voice prompt: {plugin_id}/{prompt_id}")

    entries = commands.get("commands")
    require(isinstance(entries, list) and len(entries) == 12, f"{plugin_id} must contain 12 command groups")
    ids = [entry.get("command_id") for entry in entries]
    require(len(set(ids)) == len(ids) and all(isinstance(value, str) and value for value in ids),
            f"{plugin_id} has missing or duplicate command IDs")
    contracts = {}
    for entry in entries:
        phrases = entry.get("phrases")
        require(isinstance(phrases, list) and 10 <= len(phrases) <= 50,
                f"{plugin_id}/{entry.get('command_id')} must contain between 10 and 50 phrases")
        require(all(isinstance(value, str) and value.strip() for value in phrases),
                f"{plugin_id}/{entry.get('command_id')} contains an empty/non-text phrase")
        require(isinstance(entry.get("intent"), str) and isinstance(entry.get("action"), str),
                f"{plugin_id}/{entry.get('command_id')} is missing its intent/action")
        require(isinstance(entry.get("allowed_states"), list) and entry["allowed_states"],
                f"{plugin_id}/{entry.get('command_id')} has no allowed states")
        contracts[entry["command_id"]] = (
            entry["intent"], entry["action"], tuple(entry["allowed_states"]),
            tuple(sorted((entry.get("extract") or {}).items())),
        )

    if shared_ids is None:
        shared_ids = set(ids)
        shared_contracts = contracts
    else:
        require(set(ids) == shared_ids, "Persian and English dictionaries have different command IDs")
        require(contracts == shared_contracts,
                "Persian and English dictionaries do not share the same intent/action/state/parameter contract")

    for path in directory.rglob("*"):
        if path.is_file():
            require(path.suffix.lower() not in FORBIDDEN_SUFFIXES,
                    f"Executable payload is forbidden in DATA package: {path.relative_to(ROOT)}")

for path in parent_dir.rglob("*"):
    if path.is_file() and path.name != "plugin.json":
        require(path.suffix.lower() not in FORBIDDEN_SUFFIXES,
                f"Executable payload is forbidden in Maps parent DATA package: {path.relative_to(ROOT)}")

print("Maps bundle source validation passed: parent + Persian/English DATA dictionaries + signed MapLibre native runtime.")