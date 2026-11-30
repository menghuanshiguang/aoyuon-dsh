#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."
output="$PWD/engine-local/generated/dsh-assets"
work=$(mktemp -d)
trap 'test -n "${work:-}" && test "$work" != / && rm -rf -- "$work"' EXIT
version=$(node -p 'require("./protocol.json").dshVersion')
pnpm --dir "$work" add --ignore-scripts --config.node-linker=hoisted --save-exact \
    "@deepseek-ai/dsh@$version" node-addon-require-builtin@0.1.10
# The upstream loader resolves the package matching process.platform/arch.
# The APK owns the ELF. Each platform package delegates to Node's addon loader.
for arch in x64 arm64; do
    name="node-addon-require-builtin-android-$arch"
    package_dir="$work/node_modules/$name"
    mkdir -p "$package_dir"
    cp -- engine-local/src/main/native-addon/index.cjs "$package_dir/index.cjs"
    printf '{"name":"%s","main":"index.cjs","license":"MIT"}\n' "$name" > "$package_dir/package.json"
done
# Android has no prebuilt node-addon-system: route its flock to a process-local lock.
node tools/patch-android-flock.mjs "$work/node_modules"
# Android also rejects link(2); the session store publishes by exclusive copy instead.
node tools/patch-android-link.mjs "$work/node_modules" "$work/.aoyuon-upstream"
cp -- engine-local/generated/dsh-android-addon/upstream/LICENSE "$work/require-builtin-LICENSE"
cp -- tools/export-descriptors.mjs "$work/"
mkdir -p "$output"
# Java extracts files into app-private storage. Package sources as one archive.
python3 - "$work" "$output/dsh-runtime.zip" <<'PY'
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
import sys

root = Path(sys.argv[1])
with ZipFile(sys.argv[2], "w", ZIP_DEFLATED, compresslevel=3) as archive:
    for base in [root / "node_modules", root / "export-descriptors.mjs", root / "require-builtin-LICENSE"]:
        candidates = sorted(base.rglob("*")) if base.is_dir() else [base]
        for path in candidates:
            relative = path.relative_to(root)
            if path.is_symlink() or not path.is_file():
                continue
            if ".bin" in relative.parts or path.suffix == ".node":
                continue
            archive.write(path, relative.as_posix())
PY
