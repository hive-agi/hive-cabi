(ns hive-cabi.ffi.basilisp
  "Python ctypes transport for the hive C ABI."
  (:import ctypes))

(defn open [path]
  (try
    {:library (ctypes/CDLL path) :closed (atom false)}
    (catch Exception error
      (throw (ex-info (str "ffi: cannot open " path ": " error)
                      {:ffi/error :open :path path :reason (str error)})))))

(defn close [lib]
  (reset! (:closed lib) true)
  nil)

(defn string [ptr]
  (when (and ptr (not= 0 ptr))
    (.decode (ctypes/string_at ptr) "utf-8")))

(defn- arg-class [type]
  (case type
    :string ctypes/c_char_p
    :pointer ctypes/c_void_p
    (throw (ex-info (str "ffi: unsupported argument type " type)
                    {:ffi/error :signature :type type}))))

(defn- ret-class [type]
  (case type
    :pointer ctypes/c_void_p
    :void nil
    (throw (ex-info (str "ffi: unsupported return type " type)
                    {:ffi/error :signature :type type}))))

(defn function [lib name arg-types ret-type]
  (when @(:closed lib)
    (throw (ex-info "ffi: library closed" {:ffi/error :closed})))
  (let [arg-classes (mapv arg-class arg-types)
        ret-class (ret-class ret-type)
        target (try (getattr (:library lib) name)
                    (catch Exception error
                      (throw (ex-info (str "ffi: missing symbol " name)
                                      {:ffi/error :symbol :symbol name}))))]
    (setattr target "argtypes" arg-classes)
    (setattr target "restype" ret-class)
    (fn [& args]
      (when @(:closed lib)
        (throw (ex-info "ffi: library closed" {:ffi/error :closed})))
      (when (not= (count arg-types) (count args))
        (throw (ex-info "ffi: wrong argument count"
                        {:ffi/error :arity :expected (count arg-types) :got (count args)})))
      (let [encoded (mapv (fn [index type value]
                            (case type
                              :string (do (when (and value (not (string? value)))
                                            (throw (ex-info "ffi: string argument required"
                                                            {:ffi/error :arg-type :index index :type type})))
                                          (when value (.encode value "utf-8")))
                              :pointer (do (when (and value (not (integer? value)))
                                             (throw (ex-info "ffi: pointer argument required"
                                                             {:ffi/error :arg-type :index index :type type})))
                                           value)))
                          (range) arg-types args)]
        (apply target encoded)))))
