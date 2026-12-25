#!/usr/bin/env bash
set -euo pipefail
umask 077
key=$(mktemp)
trap 'rm -f "$key"' EXIT
printf '%s' "${KEYSTORE_BASE64:?Missing signing keystore}" | base64 --decode > "$key"
unset KEYSTORE_BASE64
output="Storywire-${TAG:?}"
case "$1" in
    apk)
        signer="$ANDROID_HOME/build-tools/37.0.0/apksigner"
        "$signer" sign --alignment-preserved true --ks "$key" --ks-key-alias "${KEY_ALIAS:?}" \
            --ks-pass env:STORE_PASSWORD --key-pass env:KEY_PASSWORD \
            --out "$output.apk" app/build/outputs/apk/release/app-release-unsigned.apk
        "$signer" verify --print-certs "$output.apk" > certificate.txt
        sha256sum "$output.apk" > "$output.apk.sha256"
        {
            echo
            echo '~~~'
            cat "$output.apk.sha256"
            grep 'certificate SHA-256 digest:' certificate.txt
            echo '~~~'
        } >> release-notes.md
        ;;
    play)
        jarsigner -keystore "$key" -storepass:env STORE_PASSWORD -keypass:env KEY_PASSWORD \
            -signedjar "$output.aab" app/build/outputs/bundle/release/app-release.aab "${KEY_ALIAS:?}"
        jarsigner -verify -strict -keystore "$key" -storepass:env STORE_PASSWORD "$output.aab" "$KEY_ALIAS"
        ;;
    *) exit 2 ;;
esac
