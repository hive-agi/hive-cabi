(ns hive-cabi.dl-jvm-test
  "The cljw/cljrs loader loads on the JVM and stays inert there."
  (:require [clojure.test :refer [deftest is]]
            [hive-addon.protocol :as addon]
            [hive-cabi.dl :as dl]
            [hive-cabi.dl-init :as dl-init]
            [hive-spi.native.ports :as ports]))

(deftest dl-loader-is-inert-on-the-jvm
  (let [loader (dl/dl-loader)
        port (ports/open-port loader
               {:native/library "fixture" :native/abi :hive-cabi/v1
                :native/artifacts {:linux-x86_64 {:shared "/no/such/native.so"}}})]
    (is (= #{:native/unavailable} (ports/transports loader)))
    (is (= :native/unavailable (ports/host port)))
    (is (= :native/unavailable (:error/type (ports/call-op port "ops" {}))))
    (is (nil? (ports/close! port)))))

(deftest dl-port-names-the-jvm-provider
  (let [answer (ports/call-op (dl/dl-port "fixture" "/no/such/native.so") "ops" {})]
    (is (false? (:ok answer)))
    (is (re-find #"hive-cabi\.init" (str (:error answer))))))

(deftest dl-provider-constructs-on-the-jvm
  (is (= "hive.cabi" (addon/addon-id (dl-init/create-addon {})))))
