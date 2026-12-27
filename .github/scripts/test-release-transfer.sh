#!/usr/bin/env bash
set -euo pipefail
transfer="$PWD/.github/scripts/release-transfer.sh"
export RELEASE_KEYSTORE_BASE64=fixture-only
export GNUPGHOME
GNUPGHOME=$(mktemp -d)
for type in beta release; do
  cd "$(mktemp -d)"
  for flavor in github play; do
    apk="app/build/outputs/apk/$flavor/$type"
    bundle="app/build/outputs/bundle/$flavor${type^}"
    mkdir -p "$apk" "$bundle"
    echo "$flavor-$type-apk" > "$apk/app-$flavor-$type.apk"
    echo "$flavor-$type-json" > "$apk/output-metadata.json"
    echo "$flavor-$type-bundle" > "$bundle/app-$flavor-$type.aab"
    bash "$transfer" pack "$flavor" "$type"
  done
  mv app expected
  bash "$transfer" unpack
  diff -r expected app
done
