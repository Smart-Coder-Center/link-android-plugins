#!/usr/bin/env bash
set -euo pipefail

SOURCE_DIR="${1:?Read Text plugin source directory is required}"
REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ANDROID_PLATFORM="${ANDROID_PLATFORM:-35}"
BUILD_TOOLS_VERSION="${BUILD_TOOLS_VERSION:-35.0.0}"
ANDROID_JAR="${ANDROID_HOME:?ANDROID_HOME is required}/platforms/android-${ANDROID_PLATFORM}/android.jar"
D8="${ANDROID_HOME}/build-tools/${BUILD_TOOLS_VERSION}/d8"
WORK_DIR="$(mktemp -d)"
trap 'rm -rf "$WORK_DIR"' EXIT

test -f "$ANDROID_JAR" || { echo "Missing Android platform: $ANDROID_JAR" >&2; exit 2; }
test -f "$D8" || { echo "Missing D8: $D8" >&2; exit 2; }
command -v javac >/dev/null
command -v python3 >/dev/null

SRC="$REPO_ROOT/tools/read_text-runtime-src"
test -s "$SRC/eu/siacs/link/plugins/readtext/SmartPhoneticNormalizer.java"
test -s "$SRC/eu/siacs/link/plugins/readtext/ReadTextPlugin.java"
test -s "$SOURCE_DIR/dictionary.json"

mkdir -p "$WORK_DIR/classes" "$SOURCE_DIR/code"
rm -f "$SOURCE_DIR/code/classes.dex"

mapfile -t JAVA_FILES < <(find "$SRC" -type f -name '*.java' -print | sort)
if [[ "${#JAVA_FILES[@]}" -ne 2 ]]; then
  echo "Unexpected Read Text runtime Java source inventory" >&2
  exit 3
fi

javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$ANDROID_JAR" \
  -d "$WORK_DIR/classes" "${JAVA_FILES[@]}"
"$D8" --min-api 26 --lib "$ANDROID_JAR" --output "$SOURCE_DIR/code" \
  $(find "$WORK_DIR/classes" -type f -name '*.class' -print | sort)

test -s "$SOURCE_DIR/code/classes.dex"
python3 - "$SOURCE_DIR/.link-runtime-generated.json" <<'PY'
import json, sys
runtime = {
    "code_files": ["code/classes.dex"],
    "entry_class": "eu.siacs.link.plugins.readtext.ReadTextPlugin",
    "code_api_version": 1
}
with open(sys.argv[1], "w", encoding="utf-8") as output:
    json.dump(runtime, output, ensure_ascii=False, indent=2)
    output.write("\n")
PY
echo "Built signed Read Text normalizer DEX runtime."
