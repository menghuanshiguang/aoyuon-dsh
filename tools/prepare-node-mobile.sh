#!/usr/bin/env bash
set -euo pipefail

repo=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
version=24.20.0-0
sha=f5ffbaf4f2679fa9180b0758c637c2f8fc8828300f95129badf213a028fb37bb
name="nodejs-mobile-android-$version.zip"
output="$repo/engine-local/generated/node-mobile"
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
curl --fail --location --silent --show-error --retry 3 \
    "https://github.com/digidem/nodejs-mobile/releases/download/v$version/$name" -o "$tmp/$name"
printf '%s  %s\n' "$sha" "$tmp/$name" | sha256sum --check
unzip -q "$tmp/$name" -d "$tmp/unpacked"
header=$(find "$tmp/unpacked" -type f -path '*/include/node/node.h' -print -quit)
test -n "$header"
source_dir=${header%/include/node/node.h}
for abi in arm64-v8a x86_64; do
    test -s "$source_dir/bin/$abi/libnode.so"
    mkdir -p "$output/bin/$abi"
    cp -- "$source_dir/bin/$abi/libnode.so" "$output/bin/$abi/libnode.so"
done
mkdir -p "$output/include"
cp -R -- "$source_dir/include/." "$output/include/"
printf 'Node on Mobile %s prepared for arm64-v8a and x86_64\n' "$version"
