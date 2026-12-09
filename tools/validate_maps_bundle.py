#!/usr/bin/env python3
"""Validate the source manifests and locale payloads for the unified Link AI Maps bundle."""
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PARENT_ID = "link.ai.maps"
MAPS_RUNTIME_ID = "runtime.maplibre-android-opengl"
DICTIONARY_VERSION = "1.0.4"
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

traffic_model = read_json(parent_dir / "traffic-calculation.json")
require(traffic_model.get("schema_version") == 1, "Unsupported traffic calculation model schema")
require(traffic_model.get("label_fa") == "محاسبه ترافیک", "Unexpected traffic calculation UI label")
weights = traffic_model.get("weights") or {}
weight_keys = {"travel_speed", "road_class", "intersection_density", "time_window", "urban_context"}
require(set(weights) == weight_keys and all(isinstance(value, (int, float)) and 0 <= value <= 1
        for value in weights.values()), "Traffic model weights are missing or invalid")
require(abs(sum(weights.values()) - 1.0) < 0.001, "Traffic model weights must sum to 1")
thresholds = traffic_model.get("thresholds") or {}
require(0 < thresholds.get("orange", 0) < thresholds.get("red", 0) < 1,
        "Traffic model severity thresholds are invalid")
for field in ("expected_speed_kmh", "road_factors"):
    require(isinstance(traffic_model.get(field), dict)
            and {"highway", "arterial", "local", "unknown"}.issubset(traffic_model[field]),
            f"Traffic model is missing {field} road classes")
require(30 <= traffic_model.get("segment_length_meters", 0) <= 500
        and 80 <= traffic_model.get("marker_spacing_meters", 0) <= 1000,
        "Traffic model segment/marker spacing is invalid")
require(isinstance(traffic_model.get("rush_windows"), list),
        "Traffic model rush_windows must be a list")
require(isinstance(traffic_model.get("weekend_days"), list)
        and all(isinstance(day, int) and 1 <= day <= 7 for day in traffic_model["weekend_days"]),
        "Traffic model weekend_days must use Calendar weekday values 1..7")

dependencies = parent.get("dependencies", [])
require(isinstance(dependencies, list), "Maps parent dependencies must be a list")
dependency_ids = [item.get("id") for item in dependencies if isinstance(item, dict)]
require(len(dependency_ids) == len(dependencies)
        and all(isinstance(plugin_id, str) and plugin_id for plugin_id in dependency_ids),
        "Maps parent contains an invalid dependency entry")
require(len(set(dependency_ids)) == len(dependency_ids),
        "Maps parent contains duplicate dependencies")
require(not (set(dependency_ids) & set(CHILDREN)),
        "Unified Maps package must not expose separate dictionary dependencies")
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
    "Maps bundle components must list both required locale dictionaries at 1.0.4",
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
    directory = parent_dir / language
    commands = read_json(directory / "commands.json")
    voice_flow = read_json(directory / "voice-flow.json")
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
    for payload in directory.rglob("*"):
        if payload.is_file():
            require(payload.suffix.lower() not in FORBIDDEN_SUFFIXES,
                    f"Executable payload is forbidden in unified Maps DATA package: {payload.relative_to(ROOT)}")

for path in parent_dir.rglob("*"):
    if path.is_file() and path.name != "plugin.json":
        require(path.suffix.lower() not in FORBIDDEN_SUFFIXES,
                f"Executable payload is forbidden in Maps parent DATA package: {path.relative_to(ROOT)}")

print("Maps bundle source validation passed: one unified parent package with Persian/English dictionaries + signed MapLibre native runtime.")