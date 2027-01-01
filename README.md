# hive-cabi

<!-- hive-badges -->

[![Clojars Project](https://img.shields.io/clojars/v/io.github.hive-agi/hive-cabi.svg)](https://clojars.org/io.github.hive-agi/hive-cabi)
[![cljdoc](https://cljdoc.org/badge/io.github.hive-agi/hive-cabi)](https://cljdoc.org/d/io.github.hive-agi/hive-cabi/CURRENT)
[![release](https://github.com/hive-agi/hive-cabi/actions/workflows/release.yml/badge.svg)](https://github.com/hive-agi/hive-cabi/actions/workflows/release.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](https://opensource.org/licenses/MIT)

<!-- /hive-badges -->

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

## Hosts

Besides the JVM and Node, `hive-cabi.dl-init/create-addon` registers the same `:native/loader` slot through the C FFI of two native Clojure hosts:

- **cljw: proven**, on ClojureWasm 1.15.9 with hive-spi 1.4.15. Later hive-spi releases, including the one in this repository's `deps.edn`, do not load on cljw yet.
- **cljrs: pending**, because released Malli does not load there yet.

It opens Linux x86_64 shared libraries only. A relative artifact path is looked up in the colon-separated `HIVE_CABI_NATIVE_PATH`, then in `CLASSPATH`, then in the working directory. It does not read inside jars: unpack the library first.

To repeat the cljw check, put this `deps.edn` in an empty directory:

```clojure
{:paths ["/path/to/hive-cabi/src" "/path/to/hive-cabi/test"]
 :deps {org.clojure/data.json {:mvn/version "2.5.2"}
        metosin/malli {:mvn/version "0.20.3"}
        io.github.hive-agi/hive-addon {:mvn/version "1.1.19"}
        io.github.hive-agi/hive-spi {:mvn/version "1.4.15"}}}
```

and run there, with a directory that holds `libvectorcraft.so` and `libautopdf.so`:

```sh
export HIVE_POLYGLOT_NATIVE=/path/to/native
export HIVE_CABI_NATIVE_PATH="$HIVE_POLYGLOT_NATIVE"
cljw -M -m hive-cabi.dl-oracle
```

With the same `HIVE_POLYGLOT_NATIVE`, `clojure -M:test -n hive-cabi.ffm-oracle-test` in this repository prints the JVM reference: the `ORACLE` lines must be identical. Without the libraries that test is skipped with a message.

MIT licensed.
