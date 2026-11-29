from hashlib import sha256
from io import BytesIO
from pathlib import Path
import json
import struct
import sys
from zipfile import ZipFile


ABIS = {"arm64-v8a": (183, "arm64"), "x86_64": (62, "x64")}
LIBRARIES = ("libnode.so", "libaoyuon_require_builtin.so")


def verify_library(apk, path, expected_machine):
    data = apk.read(path)
    if len(data) < 64 or not data.startswith(b"\x7fELF\x02\x01\x01"):
        raise ValueError(f"{path} is not a little-endian ELF64 image")
    kind, machine = struct.unpack_from("<HH", data, offset=16)
    if kind != 3 or machine != expected_machine:
        raise ValueError(f"{path}: expected ET_DYN machine={expected_machine}, got type={kind} machine={machine}")
    print(f"{path} machine={machine} bytes={len(data)} sha256={sha256(data).hexdigest()}")


def verify_apk(path):
    with ZipFile(path) as apk:
        for abi, (machine, _) in ABIS.items():
            for library in LIBRARIES:
                verify_library(apk, f"lib/{abi}/{library}", machine)

        with ZipFile(BytesIO(apk.read("assets/dsh-runtime.zip"))) as runtime:
            for _, arch in ABIS.values():
                package = f"node-addon-require-builtin-android-{arch}"
                root = f"node_modules/{package}/"
                manifest = json.loads(runtime.read(root + "package.json"))
                if manifest.get("name") != package or manifest.get("main") != "index.cjs":
                    raise ValueError(f"{package}: incorrect loader package manifest")
                if not runtime.read(root + "index.cjs"):
                    raise ValueError(f"{package}: loader is empty")
                print(f"assets/dsh-runtime.zip contains {package}/index.cjs")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit(f"Usage: {Path(sys.argv[0]).name} APK")
    verify_apk(sys.argv[1])
