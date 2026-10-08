(ns hive-cabi.dl-oracle
  "Cross-host C ABI oracle and port laws; prints comparable canonical JSON rows."
  (:require [clojure.data.json :as json]
            [clojure.test :refer [deftest is run-tests]]
            [hive-addon.protocol :as addon]
            [hive-cabi.dl :as dl]
            [hive-cabi.dl-init :as init]
            [hive-cabi.program :as program]
            [hive-spi.native.ports :as ports]
            [hive-spi.native.registry :as registry]))

(defn- fixture-path [library]
  (str #?(:cljr (System.Environment/GetEnvironmentVariable "HIVE_POLYGLOT_NATIVE")
          :default (System/getenv "HIVE_POLYGLOT_NATIVE"))
       "/lib" library ".so"))

(defn- spec [library path]
  {:native/library library
   :native/abi :hive-cabi/v1
   :native/artifacts {:linux-x86_64 {:shared path}}})

(defn- canonical [value]
  (cond
    (map? value) (into (sorted-map) (map (fn [[key item]] [key (canonical item)]) value))
    (sequential? value) (mapv canonical value)
    :else value))

(defn- monotonic-nanos []
  #?(:cljr (long (* (/ 1000000000.0 System.Diagnostics.Stopwatch/Frequency)
                  (System.Diagnostics.Stopwatch/GetTimestamp)))
     :default (System/nanoTime)))

(defn- median-ms [f]
  (let [times (vec (sort (for [_ (range 21)]
                           (let [start (monotonic-nanos)]
                             (f)
                             (/ (- (monotonic-nanos) start) 1000000.0)))))]
    (nth times 10)))

(deftest live-ffi-oracle
  (if-not #?(:cljr (System.Environment/GetEnvironmentVariable "HIVE_POLYGLOT_NATIVE")
             :default (System/getenv "HIVE_POLYGLOT_NATIVE"))
    (println "SKIP dl-oracle: HIVE_POLYGLOT_NATIVE absent")
    (do
      (doseq [[library op] [["vectorcraft" "ui.tool.list"]
                            ["autopdf" "capabilities"]]]
        (let [port (ports/open-port (dl/dl-loader) (spec library (fixture-path library)))]
          (try
            (is (= dl/host-transport (ports/host port)))
            (doseq [[operation request] [["ops" {}] [op {}] ["__unknown_hive_cabi_op__" {}]]]
              (let [answer (ports/call-op port operation request)]
                (is (boolean? (:ok answer)) (pr-str answer))
                (is (= (not= operation "__unknown_hive_cabi_op__") (:ok answer)))
                (println "ORACLE" (json/write-str (canonical [library operation answer])))))
            (let [error (ports/call-op port "ops" {:unsupported (fn [] nil)})]
              (is (= :native/failed (:error/type error))))
            (println "MEDIAN" library (median-ms #(ports/call-op port "ops" {})))
            (finally (ports/close! port)))
          (is (= :native/unavailable (:error/type (ports/call-op port "ops" {}))))))
      (let [port (ports/open-port (dl/dl-loader) (spec "missing" "/no/such/libmissing.so"))]
        (is (= :native/unavailable (:error/type (ports/call-op port "ops" {}))))
        (ports/close! port))
      (let [relative (spec "autopdf" "libautopdf.so")
            port (ports/open-port (dl/dl-loader) relative)]
        (is (= dl/host-transport (ports/host port)) "HIVE_CABI_NATIVE_PATH resolves relative artifacts")
        (is (:ok (ports/call-op port "ops" {})))
        (ports/close! port))
      (let [port (ports/open-port (dl/dl-loader)
                   (assoc (spec "autopdf" (fixture-path "autopdf"))
                          :native/transports [:node/ffi]))]
        (is (= :native/unavailable (:error/type (ports/call-op port "ops" {}))))
        (ports/close! port)))))

(deftest provider-registration-and-program
  (let [provider (init/create-addon {})
        instance (program/addon-ctor
                   {:addon/id "oracle.program"
                    :library-spec (spec "autopdf" (fixture-path "autopdf"))})]
    (try
      (is (nil? (registry/loader)))
      (is (= :degraded (:status (addon/health instance))))
      (is (:success? (addon/initialize! provider {})))
      (is (some? (registry/loader)))
      (is (= 4 (count (addon/tools instance))))
      (is (= :ok (:status (addon/health instance))))
      (finally
        (addon/shutdown! instance)
        (addon/shutdown! provider)
        (is (nil? (registry/loader)))))))

(defn -main [& _]
  (run-tests 'hive-cabi.dl-oracle))
