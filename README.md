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

Wrap each build/test invocation with the resource scope and timeout required
by the contributor policy. The oracle prints `ORACLE` canonical JSON rows and
`MEDIAN` milliseconds over 21 calls for each native host; compare the six
`ORACLE` lines byte-for-byte with the JVM reference.

### ClojureCLR (raw ABI diagnostic)

Install .NET SDK 9 and local tools Clojure.Main 1.12.2 and Clojure.Cljr
0.1.0-alpha6 under `$HOME/.local/share/hive/dialects`. From hive-cabi:

```sh
export DOTNET_ROOT="$HOME/.local/share/hive/dialects/dotnet"
export PATH="$HOME/.local/share/hive/dialects/clr:$DOTNET_ROOT:$PATH"
export HIVE_POLYGLOT_NATIVE="$HOME/PP/hive/hive-polyglot/native"
cd /tmp
cljr -Sdeps "{:paths [\"$HOME/PP/hive/hive-cabi-wt/clojureclr/src\" \"$HOME/PP/hive/hive-cabi-wt/clojureclr/test\"]}" -M "$HOME/PP/hive/hive-cabi-wt/clojureclr/test/hive_cabi/clojureclr_ffi_oracle.cljc"
# Shared oracle attempt with the extracted real jars in /tmp/clojureclr-deps:
cljr -Sdeps "{:paths [\"/tmp/clojureclr-deps\" \"$HOME/PP/hive/hive-cabi-wt/clojureclr/src\" \"$HOME/PP/hive/hive-cabi-wt/clojureclr/test\" \"$HOME/PP/hive/hive-spi/src\" \"$HOME/PP/hive/hive-addon-wt/clojureclr/src\"]}" -M "$HOME/PP/hive/hive-cabi-wt/clojureclr/test/hive_cabi/dl_oracle.cljc"
```

Wrap tests in `systemd-run --user --scope -q --slice=hive-lanes.slice -p
MemoryMax=6G -p CPUQuota=400% nice -n 15 timeout 120`. The first command
executes NativeLibrary, generated non-generic delegates, UTF-8 marshaling and
hive_free on both real shared libraries. Its six ORACLE-RAW rows are raw JSON,
not comparable to canonical ORACLE rows; medians over 21 calls: vectorcraft
0.154 ms, autopdf 0.017 ms. Real data.json 2.5.1 fails at import
`java.io.PrintWriter` before Malli 0.20.2 loads; no shim was used. Thus the
shared six-row byte diff is unverified. Relative artifacts also hit
`System/getenv` in dl.cljc, unresolved on CLR; use absolute paths for this
diagnostic.

### ClojureCLR second-pass shared oracle (diagnostic, not production)

The CLR-specific `clojure.data.json` port is
[clr.data.json](https://github.com/clojure/clr.data.json), tested at `f83b6a2`.
Clone it into `/tmp/clojureclr-deps-src`; put `src/main/clojure` before the
extracted JVM jar on `CLOJURE_LOAD_PATH`. Its `write-str` works on CLR; the
shared `hive-cabi.dl` JSON calls remain unchanged.

Real Malli 0.20.2 was attempted first: `(require 'malli.core)` fails in
`malli/impl/regex.cljc:464:2`, `Unable to resolve typename: ArrayDeque`.
For diagnosis **only**, `/tmp/clojureclr-diagnostic-shim` must be the FIRST
source path and contain a clearly named `malli.core` shim (`validate` returns
true, `explain` returns nil, `=>` no-op). It also needs temporary host overlays:
`hive-spi.native.ports` (`ports.cljc:47:5` fails compiling `reify*` with
NullReferenceException), `hive-spi.slot` (`slot.cljc:54:10` catch reader
conditional omits `:cljr`, resolves classname `_`), and `System` (`getenv`
translates to `System.Environment/GetEnvironmentVariable`; `nanoTime` to
`DateTime` ticks * 100 after subtracting an epoch to avoid overflow).
These overlays are local diagnostics, **not** installed or production code.

From this checkout, after creating the explicitly diagnostic overlays:

```sh
export DOTNET_ROOT="$HOME/.local/share/hive/dialects/dotnet"
export HIVE_POLYGLOT_NATIVE="$HOME/PP/hive/hive-polyglot/native"
export HIVE_CABI_NATIVE_PATH="$HIVE_POLYGLOT_NATIVE"
export CLOJURE_LOAD_PATH="/tmp/clojureclr-diagnostic-shim:/tmp/clojureclr-deps-src/src/main/clojure:$PWD/src:$PWD/test:$HOME/PP/hive/hive-spi/src:$HOME/PP/hive/hive-addon-wt/clojureclr/src"
systemd-run --user --scope -q --slice=hive-lanes.slice -p MemoryMax=6G -p CPUQuota=400% nice -n 15 timeout 100 "$HOME/.local/share/hive/dialects/clr/Clojure.Main" -e '(require (quote System)) (load-file "test/hive_cabi/dl_oracle.cljc") (hive-cabi.dl-oracle/-main)' > /tmp/clr-dl-oracle.log 2>&1
systemd-run --user --scope -q --slice=hive-lanes.slice -p MemoryMax=6G -p CPUQuota=400% nice -n 15 timeout 95 clojure -J-Xmx2g -M:test -n hive-cabi.ffm-oracle-test > /tmp/jvm-ffm-oracle.log 2>&1
grep '^ORACLE ' /tmp/clr-dl-oracle.log > /tmp/clr-oracle.lines
grep '^ORACLE ' /tmp/jvm-ffm-oracle.log > /tmp/jvm-oracle.lines
cmp /tmp/clr-oracle.lines /tmp/jvm-oracle.lines
```

The **shared** `dl_oracle.cljc` emitted six ORACLE lines byte-identical to
JVM FFM (`cmp` exit 0), with 2 tests, 29 assertions, 0 failures/errors on
CLR under these overlays; relative `libautopdf.so` resolves through
`HIVE_CABI_NATIVE_PATH`. Medians over 21 calls: vectorcraft 1.1083 ms,
autopdf 0.2333 ms (diagnostic `DateTime` tick clock, 100 ns precision).
This does NOT certify real Malli validation or unmodified hive-spi on CLR.

### ClojureCLR third pass: staging sources (2026-10-07)

The shared `dl_oracle.cljc` now uses `:cljr` branches for the fixture environment
variable (`System.Environment/GetEnvironmentVariable`) and monotonic clock
(`System.Diagnostics.Stopwatch/GetTimestamp`, scaled by `Frequency`). JVM paths
remain `System/getenv` and `System/nanoTime`; no `System` overlay remains.
`clr.data.json` from `/tmp/clojureclr-deps-src/src/main/clojure` is real JSON
source, not a shim. The hive-dsl staging catch fixes allow the portable oracle
to run without load-time overrides.

Real Malli 0.20.2 minimal repro on CLR:

```clojure
;; CLOJURE_LOAD_PATH=/tmp/clojureclr-deps Clojure.Main -e "(require 'malli.core)"
;; Syntax error (ArgumentException) compiling fn* at (malli/impl/regex.cljc:464:2).
;; Unable to resolve typename: ArrayDeque
(defn- empty-stack? [^ArrayDeque stack]
  #?(:clj (.isEmpty stack), :cljs (zero? (alength stack))))
```

Malli's `malli.impl.regex` imports `ArrayDeque` only for `:clj`/`:bb`; neither
`make-stack` nor `empty-stack?`, the cache array and hash path, nor the driver
fields have CLR implementations. Suggested upstream fix: add **coherent** `:cljr`
branches using `System.Collections.Generic.Stack`1` or an equivalent (Push,
Pop, Count), `object-array` and CLR-compatible mutable field hints/cache hashing;
run Malli's regex and schema tests before removing the diagnostic shim. Removing
only the `ArrayDeque` hint does not resolve the subsequent host branches.

Malli-only shim against unmodified hive-spi staging PR #7 (`3ceac74`) still
fails `Syntax error (NullReferenceException) compiling reify* at
(hive_spi/native/ports.cljc:47:5)`. Minimal CLR repro:

```clojure
(defonce flag (atom false))
(when (compare-and-set! flag false true) (defprotocol P (a [x y z])))
(defn foo [] (reify P (a [_ _op _request] nil)))
```

The CLR compiler cannot resolve a protocol dynamically declared under this
CAS guard when compiling `reify`; replacing the guard with `(when true ...)`
compiles. The PR #7 argument rename alone cannot fix it. Suggested upstream
SPI fix: reader-conditionally define CLR protocols unconditionally while
preserving the JVM protocol-reload guard, and test reloading. Staging
`hive-spi.slot` loads cleanly and no longer needs an overlay.

**Remaining diagnostic overlays: exactly two**, `malli.core` and
`hive-spi.native.ports` (unconditionally declared protocols), on the FIRST
source path. There is no `System` or `hive-spi.slot` overlay. These are
not production code; the Malli shim never validates schema.

With these two diagnostic shims in `/tmp/clojureclr-third-overlay`:

```sh
export DOTNET_ROOT="$HOME/.local/share/hive/dialects/dotnet"
export HIVE_POLYGLOT_NATIVE="$HOME/PP/hive/hive-polyglot/native"
export HIVE_CABI_NATIVE_PATH="$HIVE_POLYGLOT_NATIVE"
export CLOJURE_LOAD_PATH="/tmp/clojureclr-third-overlay:/tmp/clojureclr-deps-src/src/main/clojure:/tmp/clojureclr-deps:$PWD/src:$PWD/test:$HOME/PP/hive/hive-spi-wt/staging-ro/src:$HOME/PP/hive/hive-addon-wt/clojureclr/src"
systemd-run --user --scope -q --slice=hive-lanes.slice -p MemoryMax=6G -p CPUQuota=400% nice -n 15 timeout 85 "$HOME/.local/share/hive/dialects/clr/Clojure.Main" -e '(load-file "test/hive_cabi/dl_oracle.cljc") (hive-cabi.dl-oracle/-main)' > /tmp/clr-dl-third-port-overlay.log 2>&1
systemd-run --user --scope -q --slice=hive-lanes.slice -p MemoryMax=6G -p CPUQuota=400% nice -n 15 timeout 95 clojure -J-Xmx2g -M:test -n hive-cabi.ffm-oracle-test > /tmp/jvm-ffm-third.log 2>&1
grep '^ORACLE ' /tmp/clr-dl-third-port-overlay.log > /tmp/clr-third-port-oracle.lines
grep '^ORACLE ' /tmp/jvm-ffm-third.log > /tmp/jvm-third-oracle.lines
cmp /tmp/clr-third-port-oracle.lines /tmp/jvm-third-oracle.lines
```

Result: six of six ORACLE lines byte-identical (`cmp` exit 0); CLR 2 tests,
29 assertions, zero failures/errors. CLR median over 21 calls: vectorcraft
1.510574 ms, autopdf 0.40087 ms using the Stopwatch clock. The Malli-only
run reaches no oracle rows because staging SPI fails `reify*`; it is not a
clean staging-source pass.
