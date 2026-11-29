#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."

revision=a58d3599a2e551d7d706d1ff796c9fd4bbaff63c
checksum=286616f15e4f12013988e45ad27a69b4968a9f059c8bd351e412505230577948
output="$PWD/engine-local/generated/dsh-android-addon"
mkdir -p "$output/upstream"
archive="$output/upstream.tar.gz"
curl -fLsS --retry 3 "https://codeload.github.com/deepseek-ai/dsh-node-addon-require-builtin/tar.gz/$revision" -o "$archive"
printf '%s  %s\n' "$checksum" "$archive" | sha256sum --check
tar -xzf "$archive" -C "$output/upstream" --strip-components=1
npm install --prefix "$output" --no-audit --no-fund --ignore-scripts --save-exact node-addon-api@8.9.0

python3 - "$output" <<'PY'
from pathlib import Path
import json
import sys

root = Path(sys.argv[1])
native = root / 'upstream/packages/native'
target, = json.loads((native / 'binding.gyp').read_text())['targets']
nodeabi, = [on for condition, on, *_ in target['conditions'] if condition == "narb_backend=='nodeabi'"]
sources = target['sources'] + nodeabi['sources']
with (root / 'sources.cmake').open('w') as out:
    out.write('set(DSH_ADDON_SOURCES\n')
    for source in sources:
        if not (native / source).is_file():
            raise SystemExit(f'Missing upstream source: {source}')
        out.write(f'    "${{DSH_ADDON_NATIVE}}/{source}"\n')
    out.write(')\n')
print(f'DSH Android addon source files: {len(sources)}')
PY
