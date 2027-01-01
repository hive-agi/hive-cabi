(ns hive-cabi.ffm-oracle-test
  "JVM FFM reference rows for the cljw/cljrs native oracle."
  (:require [clojure.data.json :as json]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [hive-cabi.loader :as loader]
            [hive-spi.native.ports :as ports]))

(defn- canonical [value]
  (cond
    (map? value) (into (sorted-map) (map (fn [[key item]] [key (canonical item)]) value))
    (sequential? value) (mapv canonical value)
    :else value))

(def ^:private oracle-ops
  [["vectorcraft" "ui.tool.list"]
   ["autopdf" "capabilities"]])

(defn- library-file [library]
  (io/file (System/getenv "HIVE_POLYGLOT_NATIVE") (str "lib" library ".so")))

(defn- skip-reason
  "Why the oracle cannot run here, or nil when every library is present."
  []
  (if-not (System/getenv "HIVE_POLYGLOT_NATIVE")
    "HIVE_POLYGLOT_NATIVE is not set"
    (when-let [missing (seq (remove #(.isFile ^java.io.File %)
                                    (map (comp library-file first) oracle-ops)))]
      (str "missing " (str/join ", " missing)))))

(if-let [reason (skip-reason)]
  (println "SKIP ffm-oracle (test not defined, not counted):" reason)
  (deftest live-ffm-oracle
    (doseq [[library op] oracle-ops]
      (let [port (ports/open-port (loader/jvm-loader)
                   {:native/library library :native/abi :hive-cabi/v1
                    :native/artifacts {:linux-x86_64 {:shared (str (library-file library))}}})]
        (try
          (is (= :jvm/ffm (ports/host port)))
          (doseq [[operation request] [["ops" {}] [op {}] ["__unknown_hive_cabi_op__" {}]]]
            (let [answer (ports/call-op port operation request)]
              (is (boolean? (:ok answer)))
              (println "ORACLE" (json/write-str (canonical [library operation answer])))))
          (finally (ports/close! port)))))))
