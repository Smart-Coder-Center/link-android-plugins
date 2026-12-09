#!/usr/bin/env bash
set -euo pipefail

SOURCE_DIR="${1:?plugin source directory is required}"
WORK_DIR="$(mktemp -d)"
trap 'rm -rf "$WORK_DIR"' EXIT

python3 - "$SOURCE_DIR" "$WORK_DIR" <<'PY'
import hashlib
import json
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from pathlib import Path

source = Path(sys.argv[1]).resolve()
work = Path(sys.argv[2]).resolve()
manifest = json.loads((source / "plugin.json").read_text(encoding="utf-8"))
descriptor = manifest.get("source") or {}
expected_version = "13.8.0"
expected_url = (
    "https://repo.maven.apache.org/maven2/org/maplibre/gl/android-sdk-opengl/"
    "13.8.0/android-sdk-opengl-13.8.0.aar"
)
if descriptor.get("type") != "maplibre_android_opengl" or descriptor.get("version") != expected_version:
    raise SystemExit("MapLibre runtime source must pin version 13.8.0")
if descriptor.get("url") != expected_url:
    raise SystemExit("MapLibre runtime URL differs from the reviewed Maven Central artifact")

allowed_hosts = {"repo.maven.apache.org", "repo1.maven.org", "maven-central.storage-download.googleapis.com", "storage.googleapis.com"}

def fetch(url: str, target: Path, maximum: int) -> bytes:
    parsed = urllib.parse.urlparse(url)
    # Maven Central may rate-limit shared GitHub-hosted runners. Try Google's
    # read-only Maven Central mirror between the canonical host and repo1.
    google_path = parsed.path
    if google_path.startswith("/maven2/"):
        google_path = google_path[len("/maven2"):]
    google_mirror = urllib.parse.urlunparse(
        parsed._replace(
            scheme="https",
            netloc="maven-central.storage-download.googleapis.com",
            path="/maven2" + google_path,
        )
    )
    mirrors = [
        url,
        google_mirror,
        urllib.parse.urlunparse(parsed._replace(netloc="repo1.maven.org")),
    ]
    last_error = None
    for mirror in mirrors:
        for attempt in range(4):
            target.unlink(missing_ok=True)
            request = urllib.request.Request(
                mirror,
                headers={
                    "User-Agent": "Link-Plugin-Packager/1.0",
                    "Accept": "application/octet-stream",
                },
            )
            digest = hashlib.sha256()
            written = 0
            try:
                with urllib.request.urlopen(request, timeout=120) as response:
                    final = urllib.parse.urlparse(response.geturl())
                    if final.scheme != "https" or final.hostname not in allowed_hosts:
                        raise SystemExit(f"Untrusted Maven redirect host: {final.hostname}")
                    with target.open("xb") as output:
                        while True:
                            chunk = response.read(1024 * 1024)
                            if not chunk:
                                break
                            written += len(chunk)
                            if written > maximum:
                                raise SystemExit(f"Upstream file exceeds size limit: {mirror}")
                            digest.update(chunk)
                            output.write(chunk)
                if written <= 0:
                    raise SystemExit(f"Empty upstream file: {mirror}")
                print(f"Downloaded {target.name} from {urllib.parse.urlparse(mirror).hostname}")
                return digest.digest()
            except urllib.error.HTTPError as error:
                last_error = error
                target.unlink(missing_ok=True)
                if error.code in (403, 404):
                    break
                if error.code != 429 and error.code < 500:
                    raise
                retry_after = error.headers.get("Retry-After")
                try:
                    delay = min(15, max(2, int(retry_after))) if retry_after else min(15, 2 ** (attempt + 1))
                except ValueError:
                    delay = min(15, 2 ** (attempt + 1))
                print(
                    f"Maven returned HTTP {error.code} for {mirror}; "
                    f"retry {attempt + 1}/4 in {delay}s",
                    file=sys.stderr,
                )
                time.sleep(delay)
            except (urllib.error.URLError, TimeoutError) as error:
                last_error = error
                target.unlink(missing_ok=True)
                delay = min(30, 2 ** (attempt + 1))
                print(
                    f"Maven download failed for {mirror}: {error}; "
                    f"retry {attempt + 1}/5 in {delay}s",
                    file=sys.stderr,
                )
                time.sleep(delay)
    raise SystemExit(
        f"Could not download {url} from Maven Central or the Google Maven mirror: {last_error}"
    )

aar_path = work / "android-sdk-opengl-13.8.0.aar"
actual_digest = fetch(expected_url, aar_path, 40 * 1024 * 1024)
checksum_method = "sha256"
checksum_path = work / "android-sdk-opengl-13.8.0.aar.sha256"
try:
    fetch(expected_url + ".sha256", checksum_path, 4096)
    checksum_text = checksum_path.read_text(encoding="ascii").strip()
    match = re.search(r"(?i)\b([0-9a-f]{64})\b", checksum_text)
    if not match:
        raise SystemExit("Maven Central returned an invalid SHA-256 checksum")
    expected_digest = bytes.fromhex(match.group(1))
    if actual_digest != expected_digest:
        raise SystemExit("MapLibre AAR SHA-256 does not match the Maven Central checksum")
except urllib.error.HTTPError as error:
    if error.code not in (403, 404):
        raise
    # Maven Central publishes SHA-1 for released artifacts; compute and record SHA-256 below.
    checksum_method = "sha1"
    checksum_path = work / "android-sdk-opengl-13.8.0.aar.sha1"
    fetch(expected_url + ".sha1", checksum_path, 4096)
    checksum_text = checksum_path.read_text(encoding="ascii").strip()
    match = re.search(r"(?i)\b([0-9a-f]{40})\b", checksum_text)
    if not match:
        raise SystemExit("Maven Central did not provide a valid SHA-1 checksum")
    sha1 = hashlib.sha1(aar_path.read_bytes()).hexdigest()
    if sha1.lower() != match.group(1).lower():
        raise SystemExit("MapLibre AAR SHA-1 does not match the Maven Central checksum")
destination = source / "lib" / "arm64-v8a"
destination.mkdir(parents=True, exist_ok=True)
with zipfile.ZipFile(aar_path) as archive:
    bad = archive.testzip()
    if bad:
        raise SystemExit(f"MapLibre AAR is corrupt at {bad}")
    entries = [
        item for item in archive.infolist()
        if item.filename.startswith("jni/arm64-v8a/") and item.filename.endswith(".so")
        and not item.is_dir()
    ]
    if not entries:
        raise SystemExit("MapLibre AAR contains no ARM64 native libraries")
    seen = set()
    for item in entries:
        name = item.filename.rsplit("/", 1)[-1]
        if not re.fullmatch(r"[A-Za-z0-9_.+-]+\.so", name) or name in seen:
            raise SystemExit(f"Unsafe or duplicate MapLibre native library: {item.filename}")
        seen.add(name)
        target = destination / name
        if target.exists():
            raise SystemExit(f"Refusing to overwrite existing runtime payload: {target}")
        with archive.open(item) as incoming, target.open("xb") as outgoing:
            while True:
                chunk = incoming.read(1024 * 1024)
                if not chunk:
                    break
                outgoing.write(chunk)

if not (destination / "libmaplibre.so").is_file():
    raise SystemExit("Pinned MapLibre AAR does not contain libmaplibre.so")

PY

command -v readelf >/dev/null || { echo "readelf is required to audit MapLibre ELF dependencies" >&2; exit 2; }

python3 - "$SOURCE_DIR" "$WORK_DIR" <<'PY'
import hashlib
import json
import re
import subprocess
import sys
from pathlib import Path

source = Path(sys.argv[1]).resolve()
work = Path(sys.argv[2]).resolve()
aar_path = work / "android-sdk-opengl-13.8.0.aar"
sha256_path = work / "android-sdk-opengl-13.8.0.aar.sha256"
sha1_path = work / "android-sdk-opengl-13.8.0.aar.sha1"
if not aar_path.is_file():
    raise SystemExit("Downloaded MapLibre AAR is missing during native runtime audit")
actual_digest = hashlib.sha256(aar_path.read_bytes()).digest()
if sha256_path.is_file():
    checksum_method = "sha256"
elif sha1_path.is_file():
    checksum_method = "sha1"
else:
    raise SystemExit("Verified Maven checksum record is missing during native runtime audit")
lib_dir = source / "lib" / "arm64-v8a"
libraries = sorted(lib_dir.glob("*.so"))
if not libraries or not any(item.name == "libmaplibre.so" for item in libraries):
    raise SystemExit("MapLibre ARM64 renderer library is missing")

system_libraries = {
    "libandroid.so", "libc.so", "libdl.so", "liblog.so", "libm.so", "libz.so",
    "libEGL.so", "libGLESv1_CM.so", "libGLESv2.so", "libGLESv3.so", "libOpenSLES.so",
    "libvulkan.so", "libjnigraphics.so", "libmediandk.so", "libnativewindow.so",
    "libaaudio.so", "libsync.so", "libcamera2ndk.so", "libamidi.so",
    "libbinder_ndk.so",
}
by_name = {item.name: item for item in libraries}
needed = {}
for library in libraries:
    header = subprocess.run(
        ["readelf", "-h", str(library)], check=True, text=True, capture_output=True
    ).stdout
    if "AArch64" not in header:
        raise SystemExit(f"Non-ARM64 ELF payload: {library.name}")
    dynamic = subprocess.run(
        ["readelf", "-d", str(library)], check=True, text=True, capture_output=True
    ).stdout
    needed[library.name] = re.findall(r"Shared library: \[(.+?)\]", dynamic)

order = []
visiting = set()
visited = set()
def visit(name):
    if name in visited:
        return
    if name in visiting:
        raise SystemExit(f"MapLibre native dependency cycle: {name}")
    visiting.add(name)
    for dependency in needed[name]:
        if dependency in by_name:
            visit(dependency)
        elif dependency not in system_libraries:
            raise SystemExit(f"Unresolved non-system dependency {dependency} required by {name}")
    visiting.remove(name)
    visited.add(name)
    order.append("lib/arm64-v8a/" + name)

for name in sorted(by_name):
    visit(name)

def digest(path):
    value = hashlib.sha256(path.read_bytes()).hexdigest()
    return {"path": path.relative_to(source).as_posix(), "size_bytes": path.stat().st_size, "sha256": value}

generated = {
    "engine_id": "maplibre-native-android-opengl",
    "engine_version": "13.8.0",
    "abis": ["arm64-v8a"],
    "load_order": order,
    "code_files": []
}
(source / ".link-runtime-generated.json").write_text(
    json.dumps(generated, indent=2) + "\n", encoding="utf-8"
)
provenance = source / "provenance"
provenance.mkdir(parents=True, exist_ok=True)
(provenance / "maplibre-runtime.json").write_text(
    json.dumps({
        "artifact": "org.maplibre.gl:android-sdk-opengl:13.8.0",
        "source_url": "https://repo.maven.apache.org/maven2/org/maplibre/gl/android-sdk-opengl/13.8.0/android-sdk-opengl-13.8.0.aar",
        "aar_sha256": actual_digest.hex(),
        "aar_size_bytes": aar_path.stat().st_size,
        "upstream_checksum_verified_with": checksum_method,
        "abi": "arm64-v8a",
        "load_order": order,
        "libraries": [digest(item) for item in libraries]
    }, indent=2) + "\n",
    encoding="utf-8"
)
print("MAPLIBRE_NATIVE_LOAD_ORDER=" + json.dumps(order))
PY
