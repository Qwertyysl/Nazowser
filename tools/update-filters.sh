#!/usr/bin/env bash
# Refreshes the filter engine and scriptlets bundled in the APK.
# The app also updates its lists by itself; this only sets the starting point.
set -euo pipefail
cd "$(dirname "$0")/.."

# Scriptlets run inside web pages, so their source is pinned.
UBLOCK_REV=${UBLOCK_REV:-2025c1699cb1dbdc317713e44b942db64af60143}
ASSETS=app/src/main/assets
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/lists" "$WORK/ublock" "$ASSETS"

python3 - "$ASSETS/filters.json" <<'PY' | while IFS=$'\t' read -r name url; do
import json, sys
for f in json.load(open(sys.argv[1])):
    if f["default"]:
        print(f["id"], f["url"], sep="\t")
PY
    curl -fsSL "$url" -o "$WORK/lists/$name.txt"
done

curl -fsSL "https://codeload.github.com/gorhill/uBlock/tar.gz/$UBLOCK_REV" | tar xz -C "$WORK/ublock" --strip-components=1
node tools/build-resources.mjs "$WORK/ublock" "$ASSETS/resources.json"
cargo run --quiet --release --manifest-path rust/Cargo.toml --bin compile-filters -- \
    "$WORK/lists" "$ASSETS/resources.json" "$ASSETS/engine.dat"
