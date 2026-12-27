#!/usr/bin/env bash
# Keep intermediate signed binaries private until every release gate passes.
set -euo pipefail
: "${RELEASE_KEYSTORE_BASE64:?Missing release keystore}"
transfer_key() {
  printf 'twidget-transfer-%s-%s' "$GITHUB_RUN_ID" "$RELEASE_KEYSTORE_BASE64" | sha256sum | cut -d' ' -f1
}
gpg_flags=(--batch --pinentry-mode loopback --passphrase-fd 3)
case "$1" in
  pack)
    flavor=$2
    type=$3
    apk="app/build/outputs/apk/$flavor/$type"
    bundle="app/build/outputs/bundle/$flavor${type^}"
    tar -cf - "$apk/app-$flavor-$type.apk" "$apk/output-metadata.json" "$bundle/app-$flavor-$type.aab" |
      gpg "${gpg_flags[@]}" --symmetric --cipher-algo AES256 -o "$flavor.gpg" 3< <(transfer_key)
    ;;
  unpack)
    for flavor in github play; do
      gpg "${gpg_flags[@]}" --decrypt "$flavor.gpg" 3< <(transfer_key) > "$RUNNER_TEMP/$flavor.tar"
      tar -xf "$RUNNER_TEMP/$flavor.tar"
    done
    ;;
  *) exit 2 ;;
esac
