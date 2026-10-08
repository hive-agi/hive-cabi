(ns hive-cabi.clojureclr-ffi-oracle
  "Diagnostic raw-C-ABI oracle when JVM-only data.json and Malli prevent dl_oracle.cljc loading."
  (:require [hive-cabi.ffi.clojureclr :as ffi]))

(defn median [f]
  (let [samples (sort (for [_ (range 21)]
                        (let [start (System.Diagnostics.Stopwatch/GetTimestamp)]
                          (f)
                          (/ (* 1000.0 (- (System.Diagnostics.Stopwatch/GetTimestamp) start))
                             System.Diagnostics.Stopwatch/Frequency))))]
    (nth samples 10)))

(let [path (or (System.Environment/GetEnvironmentVariable "HIVE_POLYGLOT_NATIVE")
               (str (System.Environment/GetEnvironmentVariable "HOME") "/PP/hive/hive-polyglot/native"))]
  (doseq [[name op] [["vectorcraft" "ui.tool.list"] ["autopdf" "capabilities"]]]
    (let [lib (ffi/open (str path "/lib" name ".so"))
          call (ffi/function lib "hive_call" [:string :string] :pointer)
          free (ffi/function lib "hive_free" [:pointer] :void)
          invoke (fn [op]
                   (let [p (call op "{}")]
                     (try (ffi/string p)
                          (finally (free p)))))]
      (try
        (doseq [operation ["ops" op "__unknown_hive_cabi_op__"]]
          (println "ORACLE-RAW" name operation (invoke operation)))
        (println "MEDIAN" name (median #(invoke "ops")))
        (finally (ffi/close lib))))))
