# hive-cabi

Loads native programs that speak the hive C ABI (`hive-cabi/v1`) into hive IAddons, in-process, on the JVM (Panama FFM) and on Node (koffi).

A native library exports two symbols:

```c
char* hive_call(const char* op, const char* request_json); /* JSON in, {"ok":true,"value":..} | {"ok":false,"error":".."} out */
void  hive_free(char*);
```

and answers the op `ops` with its catalog: `[{"name": .., "doc": .., "pure": ..}]`.

The contract (ports, schemas, the `:native/loader` registry slot) lives in [hive-spi](https://github.com/hive-agi/hive-spi) under `hive-spi.native`. This library is the mechanism:

- an IAddon that provides `:native/loader` and registers a JVM loader into the hive-spi registry;
- a generic program-addon builder: one MCP tool per op from the `ops` catalog;
- resource resolution for native binaries shipped inside a jar at `resources/native/<os>-<arch>/`;
- `npm/`: the Node loader, `@hive-agi/hive-cabi`, with TypeScript types.

A program addon depends on hive-spi only, declares `:addon/requires-capabilities #{:native/loader}`, and reports degraded (never throws) when no loader is mounted.

The JVM needs `--enable-native-access=ALL-UNNAMED` (JDK 22+).

MIT licensed.

## Hosts

JVM uses `hive-cabi.init/create-addon` (Panama FFM). Native cljw and cljrs use
`hive-cabi.dl-init/create-addon`: both register the same `:native/loader` slot
that `hive-cabi.program/addon-ctor` reads. The C FFI binds `hive_call` and
`hive_free` once per opened library, copies and frees every response, and
returns errors as envelopes. Linux x86_64 shared artifacts may be absolute or
relative to colon-separated `HIVE_CABI_NATIVE_PATH` roots, then `CLASSPATH`
roots (unpacked source/resource dirs), then the process working directory.
Jar-contained binaries must be unpacked into one of those roots first.

From the hive-cabi checkout, with `HIVE_POLYGLOT_NATIVE` pointing to the
hive-polyglot `native/` directory containing `libvectorcraft.so` and
`libautopdf.so`, use the host-specific commands below. cljw skips Maven deps:
add source roots for hive-spi, hive-addon, Malli and data.json on its classpath.
Use a cljw built with the C FFI (ClojureWasm staging, PR #31):

```sh
export HIVE_POLYGLOT_NATIVE="$HOME/PP/hive/hive-polyglot/native"
export HIVE_CABI_NATIVE_PATH="$HIVE_POLYGLOT_NATIVE"
export CLASSPATH="src:test:$HOME/PP/hive/hive-spi/src:$HOME/PP/hive/hive-addon/src:$HOME/PP/malli/src:$HOME/PP/data.json/src"
cljw -M test/hive_cabi/dl_oracle.cljc
# cljrs staging with the C FFI; -cp accepts colon-separated source roots.
cljrs run -cp "$CLASSPATH" test/hive_cabi/dl_oracle.cljc
# Reference JVM run (JDK 22+, native access enabled by :test):
clojure -J-Xmx2g -M:test -n hive-cabi.ffm-oracle-test
```

Wrap each build/test invocation with the resource scope and timeout required
by the contributor policy. The oracle prints `ORACLE` canonical JSON rows and
`MEDIAN` milliseconds over 21 calls for each native host; compare the six
`ORACLE` lines byte-for-byte with the JVM reference.
