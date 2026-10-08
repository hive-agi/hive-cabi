(ns hive-cabi.clojureclr-ffi-smoke
  (:require [hive-cabi.ffi.clojureclr :as ffi]))
(let [path (or (System.Environment/GetEnvironmentVariable "HIVE_POLYGLOT_NATIVE")
               (str (System.Environment/GetEnvironmentVariable "HOME") "/PP/hive/hive-polyglot/native"))]
  (doseq [name ["vectorcraft" "autopdf"]]
    (let [lib (ffi/open (str path "/lib" name ".so"))
          call (ffi/function lib "hive_call" [:string :string] :pointer)
          free (ffi/function lib "hive_free" [:pointer] :void)]
      (try
        (doseq [op ["ops" "__unknown_hive_cabi_op__"]]
          (let [p (call op "{}")]
            (try (println "SMOKE" name op (subs (ffi/string p) 0 (min 120 (count (ffi/string p)))))
                 (finally (free p)))))
        (finally (ffi/close lib))))))
