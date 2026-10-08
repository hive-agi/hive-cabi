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
add source roots for hive-spi and hive-addon plus extracted Malli, dynaload
and data.json jars to its classpath. From this checkout, build a cljw with
C FFI (ClojureWasm PR #31), not the older system cljw. Example source layout:

```sh
export HIVE_POLYGLOT_NATIVE="$HOME/PP/hive/hive-polyglot/native"
export HIVE_CABI_NATIVE_PATH="$HIVE_POLYGLOT_NATIVE"
mkdir -p /tmp/cabi-host-deps
(cd /tmp/cabi-host-deps &&
 jar xf "$HOME/.m2/repository/metosin/malli/0.20.2/malli-0.20.2.jar" &&
 jar xf "$HOME/.m2/repository/borkdude/dynaload/0.3.5/dynaload-0.3.5.jar" &&
 jar xf "$HOME/.m2/repository/org/clojure/data.json/2.5.1/data.json-2.5.1.jar")
export HOST_SOURCES="src:test:$HOME/PP/hive/hive-spi/src:$HOME/PP/hive/hive-addon/src:/tmp/cabi-host-deps"
/tmp/hive-cabi-cljw/bin/cljw -cp "$HOST_SOURCES" -m hive-cabi.dl-oracle
# cljrs release binary from clojurust staging (once Malli loads on cljrs):
/tmp/cabi-rust-target/release/cljrs run --src-path src --src-path test \
  --src-path "$HOME/PP/hive/hive-spi/src" \
  --src-path "$HOME/PP/hive/hive-addon/src" \
  --src-path /tmp/cabi-host-deps test/hive_cabi/dl_oracle.cljc
# Reference JVM run (JDK 22+, native access enabled by :test):
clojure -J-Xmx2g -M:test -n hive-cabi.ffm-oracle-test
```

**Current cljrs gap:** released Malli 0.20.2 fails while loading
`malli.impl.regex` (`wrong type: expected seqable, got symbol`). The cljrs
oracle was run using a temporary Malli shim supplied as the first `--src-path`
for diagnosis only, not as a production substitute. Remove this workaround
when the runtime can load Malli; the command above intentionally exposes the
failure until it is fixed.

Basilisp 0.5.1 upstream issue drafts (both reproduced without modifying Malli):

1. **Title: `inc` compiler inline references excluded `+` in Malli 0.20.2.** Repro: `basilisp run -c '(ns repro (:refer-clojure :exclude [+])) (println (inc 1))'`. Expected: `2`, as `inc` should not require an unqualified `+` binding from the user's namespace. Actual: `CompilerException: error occurred during inlining` at `(inc 1)` with cause `unable to resolve symbol '+'`. Malli's `malli.impl.regex` excludes `+` (`:refer-clojure :exclude [+ * repeat cat]`), so real Malli fails on `(inc pos)` at `regex.cljc:74`. `--inline-functions=false` passes this point, revealing issue 2; it does not cure Malli.
2. **Title: Missing `array-map` in Basilisp core blocks Malli 0.20.2.** Repro: `basilisp run --inline-functions=false -c '(println (array-map :a 1))'`. Expected: `{:a 1}` (in insertion order). Actual: `CompilerException: unable to resolve symbol 'array-map'` at analysis. Malli's `malli.impl.regex:197` uses `(apply array-map (mapcat identity unparsers))`; with function inlining disabled, loading real Malli stops at this macroexpansion. Please add the core constructor or a compatible implementation.


Wrap each build/test invocation with the resource scope and timeout required
by the contributor policy. The oracle prints `ORACLE` canonical JSON rows and
`MEDIAN` milliseconds over 21 calls for each native host; compare the six
`ORACLE` lines byte-for-byte with the JVM reference.

### Basilisp (Python ctypes)

Install user-level: `python3 -m venv ~/.local/share/hive/dialects/basilisp && ~/.local/share/hive/dialects/basilisp/bin/pip install basilisp pytest pytest-xdist`. From the hive-cabi checkout, extract Malli 0.20.2 and data.json jars under `/tmp/basilisp-deps` (as above), then try real sources:

```sh
export HIVE_POLYGLOT_NATIVE="$HOME/PP/hive/hive-polyglot/native"
export HIVE_CABI_NATIVE_PATH="$HIVE_POLYGLOT_NATIVE"
BASILISP="$HOME/.local/share/hive/dialects/basilisp/bin/basilisp"
systemd-run --user --scope -q --slice=hive-lanes.slice -p MemoryMax=6G -p CPUQuota=400% nice -n 15 timeout 90 \
  "$BASILISP" run -p /tmp/basilisp-deps -p "$HOME/PP/hive/hive-spi/src" -p src -p test test/hive_cabi/dl_oracle_basilisp.lpy
```

Malli 0.20.2 fails at `malli/impl/regex.cljc:74 (inc pos)` during inlining; with `--inline-functions=false` it fails at `malli/impl/regex.cljc:197` macroexpansion. JVM `clojure.data.json` imports `java.io` and Basilisp cannot load it. Shared `dl.cljc` now uses `:lpy` Python `os/getenv` and `json/loads`/`json/dumps`; `dl_basilisp.lpy` is the original diagnostic mirror. Shared `dl_oracle.cljc` imports `clojure.test/run-tests`, absent in Basilisp 0.5.1; `dl_oracle_basilisp_shared.lpy` is its six-row harness calling the real shared `dl.cljc` (not the mirror). For a transport-only diagnostic replace `/tmp/basilisp-deps` as the first source path with `/tmp/basilisp-diagnostic-shim` containing temporary Malli (no-op contracts) and JSON (Python json). This is **not production validation**. The old mirror's six rows equal JVM FFM after JSON key-order/whitespace normalization, but are **not raw byte-identical**. The new shared-loader diagnostic harness emits **6/6 byte-identical** ORACLE rows versus JVM FFM by sorting keys recursively and passing Python JSON `separators` as a keyword argument (`** :separators (python/list ["," ":"])`). Run with `HIVE_POLYGLOT_NATIVE="$HOME/PP/hive/hive-polyglot/native" HIVE_CABI_NATIVE_PATH="$HIVE_POLYGLOT_NATIVE" basilisp run -p /tmp/basilisp-diagnostic-shim -p "$HOME/PP/hive/hive-spi/src" -p "$HOME/PP/hive/hive-addon-wt/basilisp/src" -p src -p test test/hive_cabi/dl_oracle_basilisp_shared.lpy` (under the resource scope above). Third-pass staging SPI PR #7 rerun, with only the first-source-path diagnostic Malli + Python JSON shim, confirms 6/6 `ORACLE` rows **byte-identical** (`cmp` exit 0) to JVM FFM, using `HIVE_POLYGLOT_NATIVE=$HOME/PP/hive/hive-polyglot/native`, staging SPI source `$HOME/PP/hive/hive-spi-wt/staging-ro/src`, addon source `$HOME/PP/hive/hive-addon-wt/basilisp/src`, and `test/hive_cabi/dl_oracle_basilisp_shared.lpy` under the scoped command above. Median of 21 calls in this rerun: vectorcraft 34.847116 ms, autopdf 49.787234 ms (host load affects timing). Earlier single shared-loader run: vectorcraft 14.242 ms, autopdf 6.765 ms. This is transport diagnosis, **not Malli contract validation**. The earlier two-overlay run carried an unnecessary JSON adapter; the stricter rerun below proves it is not required on the shared loader's `:lpy` path. Never use the shim to claim Malli contract correctness.

A stricter staging rerun uses **only** `/tmp/basilisp-malli-only/malli/core.cljc` as a temporary first-path overlay (the no-validation Malli shim above), with staging hive-spi PR #7, *no JSON overlay at all*. The shared loader's `:lpy` path calls Python `json/loads` and `json/dumps`; `clojure.data.json` is not required by Basilisp. Command (from this checkout):

```sh
HIVE_POLYGLOT_NATIVE="$HOME/PP/hive/hive-polyglot/native" HIVE_CABI_NATIVE_PATH="$HOME/PP/hive/hive-polyglot/native" \
systemd-run --user --scope -q --slice=hive-lanes.slice -p MemoryMax=6G -p CPUQuota=400% nice -n 15 timeout 75 \
  "$HOME/.local/share/hive/dialects/basilisp/bin/basilisp" run \
  -p /tmp/basilisp-malli-only -p "$HOME/PP/hive/hive-spi-wt/staging-ro/src" \
  -p "$HOME/PP/hive/hive-addon-wt/basilisp/src" -p src -p test \
  test/hive_cabi/dl_oracle_basilisp_shared.lpy
```

Result: 6/6 `ORACLE` lines byte-identical with JVM FFM (`cmp` exit 0), median 21 calls: vectorcraft 28.026525 ms, autopdf 13.337378 ms. **Remaining overlay: Malli alone.** Malli validation is bypassed; this is a loader transport differential, not proof of production contracts.
