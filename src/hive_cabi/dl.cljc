(ns hive-cabi.dl
  "Shared C FFI loader for cljw and cljrs native hosts."
  (:require #?(:lpy [hive-cabi.ffi.basilisp :as ffi]
               :default [clojure.data.json :as json])
            [clojure.string :as str]
            [hive-spi.native.ports :as ports]
            [hive-spi.native.schema :as schema]
            [malli.core :as m]
            #?(:cljw [cljw.ffi :as ffi]
               :rust [clojure.rust.ffi :as ffi]))
  #?(:lpy (:import os json)))

(def host-transport #?(:cljw :cljw/wasi :rust :cljrs/dlopen :lpy :basilisp/ffi :default :native/unavailable))

(defn- error-envelope [library error]
  (let [data (ex-data error)]
    (cond-> (ports/failure (str library ": " error) :native/failed)
      data (assoc :ffi/data data))))

(defn- keywordize-json [value]
  (cond
    #?(:lpy (= (type value) (type (dict))) :default (map? value))
    (into {} (map (fn [[key item]] [(keyword key) (keywordize-json item)]))
          #?(:lpy (.items value) :default value))
    #?(:lpy (= (type value) (type (python/list))) :default (sequential? value))
    (mapv keywordize-json value)
    :else value))

(defn- invoke-native [{:keys [call free]} op request]
  (let [pointer (call op #?(:lpy (json/dumps (dict (map (fn [[k v]] [(name k) v]) request)))
                          :default (json/write-str request)))]
    (when (or (nil? pointer) (zero? pointer))
      (throw (ex-info "hive_call returned NULL" {:ffi/error :null-result})))
    (try
      (keywordize-json (#?(:lpy json/loads :default json/read-str) (ffi/string pointer)))
      (finally (free pointer)))))

(defn dl-port
  "Open a shared hive-cabi/v1 library at path; return an unavailable port on failure."
  [library path]
  (try
    (let [handle (ffi/open path)
          state (try
                  {:handle handle
                   :call (ffi/function handle "hive_call" [:string :string] :pointer)
                   :free (ffi/function handle "hive_free" [:pointer] :void)
                   :closed (atom false)}
                  (catch Exception error
                    (ffi/close handle)
                    (throw error)))]
      (reify ports/INativePort
        (library [_] library)
        (host [_] host-transport)
        (call-op [_ op request]
          (if @(:closed state)
            (ports/failure (str library ": port closed") :native/unavailable)
            (try
              (let [answer (invoke-native state op request)]
                (if (and (map? answer) (boolean? (:ok answer)))
                  answer
                  (ports/failure (str library ": malformed native envelope") :native/malformed)))
              (catch Exception error (error-envelope library error)))))
        (close! [_]
          (when (compare-and-set! (:closed state) false true)
            (ffi/close handle))
          nil)))
    (catch Exception error
      (ports/unavailable-port library (str "Cannot load " path ": " error)))))

(m/=> dl-port [:=> [:cat :string :string] :any])

(defn- candidates [artifact]
  (let [native (#?(:lpy os/getenv :default System/getenv) "HIVE_CABI_NATIVE_PATH")
        roots (concat (str/split (or native "") #":")
                      (str/split (or (#?(:lpy os/getenv :default System/getenv) "CLASSPATH") "") #":"))]
    (if (str/starts-with? artifact "/")
      [artifact]
      (distinct (concat (keep (fn [root] (when (seq root) (str root "/" artifact))) roots)
                        [artifact])))))

(defn dl-loader
  "Build a native C FFI loader for this host; invalid or absent libraries produce inert ports."
  []
  (reify ports/INativeLoader
    (transports [_] #{host-transport})
    (open-port [_ spec]
      (let [library (:native/library spec)]
        (try
          (cond
            (not (schema/valid? schema/LibrarySpec spec))
            (ports/unavailable-port library "Invalid hive-cabi/v1 LibrarySpec")
            (and (seq (:native/transports spec))
                 (not (some #{host-transport} (:native/transports spec))))
            (ports/unavailable-port library "No C FFI transport in LibrarySpec")
            :else
            (if-let [artifact (get-in spec [:native/artifacts :linux-x86_64 :shared])]
              (or (some (fn [path]
                          (let [port (dl-port library path)]
                            (when (not= :native/unavailable (ports/host port)) port)))
                        (candidates artifact))
                  (ports/unavailable-port library (str library ": shared artifact unavailable: " artifact)))
              (ports/unavailable-port library (str library ": shared artifact unavailable for linux-x86_64"))))
          (catch Exception error
            (ports/unavailable-port library (str library ": " error))))))))

(m/=> dl-loader [:=> [:cat] :any])
