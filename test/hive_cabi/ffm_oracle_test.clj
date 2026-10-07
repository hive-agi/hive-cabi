(ns hive-cabi.ffm-oracle-test
  "JVM FFM reference rows for the cljw/cljrs native oracle."
  (:require [clojure.data.json :as json]
            [clojure.test :refer [deftest is]]
            [hive-cabi.loader :as loader]
            [hive-spi.native.ports :as ports]))

(defn- canonical [value]
  (cond
    (map? value) (into (sorted-map) (map (fn [[key item]] [key (canonical item)]) value))
    (sequential? value) (mapv canonical value)
    :else value))

(deftest live-ffm-oracle
  (if-not (System/getenv "HIVE_POLYGLOT_NATIVE")
    (println "SKIP ffm-oracle: HIVE_POLYGLOT_NATIVE absent")
    (doseq [[library op] [["vectorcraft" "ui.tool.list"]
                          ["autopdf" "capabilities"]]]
      (let [path (str (System/getenv "HIVE_POLYGLOT_NATIVE") "/lib" library ".so")
            port (ports/open-port (loader/jvm-loader)
                   {:native/library library :native/abi :hive-cabi/v1
                    :native/artifacts {:linux-x86_64 {:shared path}}})]
        (try
          (is (= :jvm/ffm (ports/host port)))
          (doseq [[operation request] [["ops" {}] [op {}] ["__unknown_hive_cabi_op__" {}]]]
            (let [answer (ports/call-op port operation request)]
              (is (boolean? (:ok answer)))
              (println "ORACLE" (json/write-str (canonical [library operation answer])))))
          (finally (ports/close! port)))))))
