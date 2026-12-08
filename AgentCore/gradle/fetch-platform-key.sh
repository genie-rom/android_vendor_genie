#!/usr/bin/env bash
# SPDX-FileCopyrightText: Genie
# SPDX-License-Identifier: Apache-2.0
#
# Fetch the AOSP test platform key, which userdebug ROMs are signed with, into
# .gradle/platform-key/ (git-ignored), and turn it into a keystore for Gradle.
# Signing with it lets the Gradle build replace the system AgentCore. The key is
# public; it is fetched rather than checked in so the tree holds no key files.
#
# Gradle runs this on its own (settings.gradle.kts) when the key is missing.

set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
deps="$here/../.gradle/platform-key"
stamp="$deps/.stamp"

# Bump STAMP whenever a pin below changes, so Gradle refetches.
STAMP=2

AOSP_TAG=android-17.0.0_r1
AOSP=https://android.googlesource.com

# dest|project|path at AOSP_TAG|sha256
FILES=(
  "platform.pk8|platform/build|target/product/security/platform.pk8|1ad8ef556870edb70f69a9d3c112544c07de5162ba440d84d33f8bb0c5962875"
  "platform.x509.pem|platform/build|target/product/security/platform.x509.pem|9837de028f460c35cc8d3fa45f14eecce30f6fbfe4b93d399aef1acb80c20d14"
)

if [[ -f "$stamp" && "$(cat "$stamp")" == "$STAMP" ]]; then
  exit 0
fi

rm -rf "$deps"
mkdir -p "$deps"

for entry in "${FILES[@]}"; do
  IFS='|' read -r dest project path sha <<<"$entry"
  echo "fetch-deps: $dest" >&2
  mkdir -p "$(dirname "$deps/$dest")"
  curl -fsSL "$AOSP/$project/+/refs/tags/$AOSP_TAG/$path?format=TEXT" | base64 --decode >"$deps/$dest"
  echo "$sha  $deps/$dest" | shasum -a 256 -c --status ||
    { echo "fetch-deps: checksum mismatch for $dest" >&2; exit 1; }
done

openssl pkcs8 -inform DER -nocrypt -in "$deps/platform.pk8" -out "$deps/platform.key"
openssl pkcs12 -export -name platform -passout pass:android \
  -in "$deps/platform.x509.pem" -inkey "$deps/platform.key" \
  -out "$deps/platform.p12"

echo "$STAMP" >"$stamp"
echo "fetch-deps: done" >&2
