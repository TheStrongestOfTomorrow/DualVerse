#!/usr/bin/env bash
# Rewrites TwoYi's hardcoded io.twoyi data paths inside the prebuilt native
# libraries so the container boots against com.dualverse's data directory.
#
# Upstream: github.com/twoyi/twoyi (MPL-2.0). This script IS the source form
# of our modification to those binaries (see jniLibs/arm64-v8a/NOTICE.md).
#
# Both substitutions are SAME-LENGTH byte replacements, so the ELF string
# tables stay valid and the script is idempotent (a second run replaces
# nothing):
#   /data/data/io.twoyi/rootfs    (26) -> /data/data/com.dualverse/d   (26)
#   /data/data/io.twoyi/log.txt   (27) -> /data/data/com.dualverse/lg  (27)
#
# The container boots with cwd = <dataDir>/d, which RomManager.ensureTwoyiCompat
# creates as a symlink to <dataDir>/rootfs.

set -euo pipefail
cd "$(dirname "$0")/.."

python3 - <<'EOF'
import pathlib

PAIRS = [
    (b"/data/data/io.twoyi/rootfs",  b"/data/data/com.dualverse/d"),
    (b"/data/data/io.twoyi/log.txt", b"/data/data/com.dualverse/lg"),
]
for old, new in PAIRS:
    assert len(old) == len(new), (old, new)

targets = [
    "app/src/main/jniLibs/arm64-v8a/libtwoyi.so",
    "app/src/main/jniLibs/arm64-v8a/libOpenglRender.so",
]
for t in targets:
    p = pathlib.Path(t)
    data = p.read_bytes()
    total = sum(data.count(old) for old, _ in PAIRS)
    for old, new in PAIRS:
        data = data.replace(old, new)
    if total:
        p.write_bytes(data)
    print(f"{t}: {total} replacement(s)")
EOF

# The same literals exist in rootfs scripts/ELFs; RomManager.scrubTwoyiPaths
# applies the identical replacements to the extracted rootfs at runtime.
echo "done"
