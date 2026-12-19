# Third-party native libraries

## TwoYi components (MPL-2.0)

- `libtwoyi.so`, `libOpenglRender.so`, `libloader.so`, `libadb.so`

Source: <https://github.com/twoyi/twoyi> (TwoYi platform, © weishu and
contributors), licensed under the Mozilla Public License, v. 2.0.

### Modification

`libtwoyi.so` and `libOpenglRender.so` were modified by this repository with
**same-length byte substitutions** so the container boots against this app's
data directory instead of `io.twoyi`'s:

| Upstream (26/27 bytes) | This build (26/27 bytes) |
|---|---|
| `/data/data/io.twoyi/rootfs` | `/data/data/com.dualverse/d` |
| `/data/data/io.twoyi/log.txt` | `/data/data/com.dualverse/lg` |

The exact, reproducible modification is `scripts/patch-twoyi-paths.sh` in the
repository root; the same substitutions are applied at runtime to the extracted
rootfs by `RomManager.scrubTwoyiPaths`. The corresponding JNI entry point is
mirrored in `app/src/main/java/io/twoyi/Renderer.java`.

## Other

- `libp7zip.so` — hzy3774/AndroidP7zip (LGPL), via the `P7ZipApi` Kotlin binding.
