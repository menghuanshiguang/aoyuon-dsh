#!/usr/bin/env bash
# Remaining half of tools/prepare-dsh-engine.sh, run by hand because the wrapper's mktemp path
# confused pnpm. The dependency install already happened in $work; this patches it and zips it.
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."
work="D:/dsh/ds-bot/.build/tmp/tmp.gZx7gJmYZW"
output="$PWD/engine-local/generated/dsh-assets"
for arch in x64 arm64; do
    name="node-addon-require-builtin-android-$arch"
    package_dir="$work/node_modules/$name"
    mkdir -p "$package_dir"
    cp -- engine-local/src/main/native-addon/index.cjs "$package_dir/index.cjs"
    printf '{"name":"%s","main":"index.cjs","license":"MIT"}\n' "$name" > "$package_dir/package.json"
done
node tools/patch-android-flock.mjs "$work/node_modules"
node tools/patch-android-link.mjs "$work/node_modules" "$work/.aoyuon-upstream"
cp -- engine-local/generated/dsh-android-addon/upstream/LICENSE "$work/require-builtin-LICENSE"
cp -- tools/export-descriptors.mjs "$work/"
mkdir -p "$output"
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
ls -la "$output"; echo "zip done"
