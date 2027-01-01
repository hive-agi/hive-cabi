(ns hive-cabi.no-ffi
  "Stand-in for the host FFI namespace where neither cljw nor cljrs provides one,
   so hive-cabi.dl compiles there and its ports open as unavailable.")

(defn- unsupported []
  (throw (ex-info "No C FFI on this host; on the JVM use hive-cabi.init"
                  {:ffi/error :unsupported-host})))

(defn open [_path] (unsupported))

(defn function [_handle _symbol _arg-types _return-type] (unsupported))

(defn close [_handle] (unsupported))

(defn string [_pointer] (unsupported))
