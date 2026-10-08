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

### Phel / PHP FFI

Phel v0.39.0 on PHP 8.5.11 currently fails before loading user code with
`Import in 'ns must be Lists.` (also for `phel eval '(+ 1 2)'` and the
clojure-test-suite `composer test`); `hive-cabi.dl-oracle` cannot run in Phel.
The `:phel` reader arm selects `hive-cabi.ffi.phel` and `:phel/ffi`, but is
**unverified** until the runtime bootstraps. Real Malli 0.20.2 was extracted
under `/tmp/phel-deps`; no Malli form can be reached before this bootstrap error.
The independent `dl_phel.php` PHP FFI diagnostic mirror exercises the *same*
`hive_call` / `hive_free` library contract; it is not an IAddon validation.

```sh
cd "$HOME/PP/hive/hive-cabi-wt/phel"
export HIVE_POLYGLOT_NATIVE="$HOME/PP/hive/hive-polyglot/native"
export HIVE_CABI_NATIVE_PATH="$HIVE_POLYGLOT_NATIVE"
systemd-run --user --scope -q --slice=hive-lanes.slice -p MemoryMax=6G -p CPUQuota=400% nice -n 15 timeout 90 php -d ffi.enable=true test/hive_cabi/dl_oracle_phel.php
systemd-run --user --scope -q --slice=hive-lanes.slice -p MemoryMax=6G -p CPUQuota=400% nice -n 15 timeout 180 env JAVA_TOOL_OPTIONS=-Xmx2g clojure -M:test -n hive-cabi.ffm-oracle-test
# compare only the six ORACLE lines from each command, excluding MEDIAN timings
```

The PHP diagnostic's six ORACLE rows are byte-identical with the JVM FFM
reference; 21-call medians on this host: vectorcraft 0.19615 ms, autopdf
0.017745 ms. This proves PHP ext-ffi can call the libraries, not that the
Phel loader or Malli works.

Second pass (PHP 8.5.11, pinned Phel 0.39.0): the apparent global bootstrap
failure was a suite source compatibility error, not a PHP version regression.
Phel's namespace scanner scans the **current working directory** even for
`eval`; `test/clojure/string_test/replace.cljc` puts a Clojure ns docstring
before `(:require ...)`, but Phel `NsSymbol.php` expects every element after
`(ns name ...)` to be a list. It throws `Import in 'ns must be Lists.` on that
string. A clean Composer ^0.39 directory evaluates `(+ 1 2)` to 3; changing
only the PHP interpreter to 8.4.26 leaves the suite failure unchanged. A
*vendor-only, uncommitted diagnostic shim* skipping string ns imports unblocks
suite evaluation; the suite still skips 142 compile-error files and aborts the
full run before printing pass/fail/error counts (filtered test: Passed 0,
Failed 0, Error 0, Total 0, 142 skipped). Do not count the filtered zero as a
full-suite result.

`dl.cljc` cannot load on Phel: `phel run src/hive_cabi/dl.cljc` reports
`Cannot resolve symbol 'ports/failure'` (hive-spi's `defprotocol` in guarded
`when` is not available to the Phel compiler); `malli.core` 0.20.2 itself
fails at its first `(:refer-clojure ...)` ns clause with `Unexpected keyword
refer-clojure encountered in 'ns`. The actual Phel native mirror is therefore
`src/hive_cabi/dl_phel.phel`, built on the Phel source
`src/hive_cabi/ffi/phel.cljc` (not the PHP diagnostic mirror). PHP class
`FFI` must be written `\FFI` in Phel interop; Phel JSON encodes an empty
map as `[]`, so the loader explicitly sends `{}` for empty requests.

```sh
cd "$HOME/PP/hive/hive-cabi-wt/phel"
export HIVE_POLYGLOT_NATIVE="$HOME/PP/hive/hive-polyglot/native"
export HIVE_CABI_NATIVE_PATH="$HIVE_POLYGLOT_NATIVE"
systemd-run --user --scope -q --slice=hive-lanes.slice -p MemoryMax=6G -p CPUQuota=400% nice -n 15 timeout 60 "$HOME/PP/clojure-test-suite-wt/phel/vendor/bin/phel" run test/hive_cabi/dl_oracle_phel.phel | grep '^ORACLE ' > /tmp/cabi-phel.oracle
systemd-run --user --scope -q --slice=hive-lanes.slice -p MemoryMax=6G -p CPUQuota=400% nice -n 15 timeout 100 clojure -J-Xmx2g -M:test -n hive-cabi.ffm-oracle-test | grep '^ORACLE ' > /tmp/cabi-jvm.oracle
diff -u /tmp/cabi-jvm.oracle /tmp/cabi-phel.oracle
```

Six Phel ORACLE lines match JVM FFM **byte for byte**; 21-call medians on
this host: vectorcraft 1.624 ms, autopdf 0.651 ms. This proves native Phel
FFI at the transport seam, not the full hive-spi IAddon protocol.
