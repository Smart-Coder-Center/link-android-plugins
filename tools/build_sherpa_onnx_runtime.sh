#!/usr/bin/env bash
set -euo pipefail

SOURCE_DIR="${1:?Sherpa runtime plugin source directory is required}"
VERSION="1.13.8"
ARCHIVE_NAME="sherpa-onnx-static-link-onnxruntime-${VERSION}.aar"
ARCHIVE_URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/v${VERSION}/${ARCHIVE_NAME}"
EXPECTED_SIZE="38691998"
EXPECTED_SHA256="b22c3fc1b6a45666d28892bb2f7694beeb77a8362d7ebd77c1a5431ec9435471"
ARCHIVE_ENTRY="jni/arm64-v8a/libsherpa-onnx-jni.so"
ARCHIVE="${RUNNER_TEMP:-/tmp}/${ARCHIVE_NAME}"
OUTPUT="${SOURCE_DIR}/lib/arm64-v8a/libsherpa-onnx-jni.so"

mkdir -p "$(dirname "$OUTPUT")"
curl --fail --location --retry 3 --retry-all-errors --connect-timeout 20 \
  "$ARCHIVE_URL" --output "$ARCHIVE"
ACTUAL_SIZE="$(wc -c < "$ARCHIVE" | tr -d ' ')"
ACTUAL_SHA256="$(sha256sum "$ARCHIVE" | awk '{print $1}')"
[[ "$ACTUAL_SIZE" == "$EXPECTED_SIZE" ]] || {
  echo "Sherpa AAR size mismatch: expected $EXPECTED_SIZE, got $ACTUAL_SIZE" >&2
  exit 2
}
[[ "$ACTUAL_SHA256" == "$EXPECTED_SHA256" ]] || {
  echo "Sherpa AAR SHA-256 mismatch" >&2
  exit 3
}

python3 - "$ARCHIVE" "$ARCHIVE_ENTRY" "$OUTPUT" <<'PY'
import pathlib, struct, sys, zipfile
archive, member, output = sys.argv[1:]
with zipfile.ZipFile(archive) as z:
    matches = [item for item in z.infolist() if item.filename == member]
    if len(matches) != 1 or matches[0].is_dir() or matches[0].file_size <= 0:
        raise SystemExit("Pinned Sherpa AAR must contain exactly one non-empty ARM64 JNI library")
    data = z.read(matches[0])
if len(data) < 20 or data[:4] != b"\\x7fELF" or data[4] != 2 or data[5] != 1:
    raise SystemExit("Sherpa JNI payload is not a little-endian ELF64 library")
machine = struct.unpack_from("<H", data, 18)[0]
if machine != 183:
    raise SystemExit(f"Sherpa JNI payload has unexpected ELF machine: {machine}")
target = pathlib.Path(output)
target.parent.mkdir(parents=True, exist_ok=True)
target.write_bytes(data)
PY

test -s "$OUTPUT"
echo "Prepared pinned Sherpa ONNX ${VERSION} ARM64 native runtime."
