(ns hive-cabi.ffi.phel
  "Phel's PHP ext-ffi transport for the hive C ABI."
  (:use FFI)
  (:use Throwable))

(defn open [path]
  (try
    {:ffi (php/:: \FFI (cdef "char* hive_call(const char* op, const char* request_json); void hive_free(char*);" path))
     :closed (atom false)}
    (catch Throwable e
      (throw (ex-info (str "ffi: cannot open " path " error=" (php/-> e (getMessage))) {:ffi/error :open :path path :reason (str e)})))))

(defn function [lib name arg-types ret-type]
  (when-not (or (and (= name "hive_call") (= arg-types [:string :string]) (= ret-type :pointer))
                (and (= name "hive_free") (= arg-types [:pointer]) (= ret-type :void)))
    (throw (ex-info "ffi: unsupported signature" {:ffi/error :signature :symbol name})))
  (fn [& args]
    (when @(:closed lib)
      (throw (ex-info "ffi: library closed" {:ffi/error :closed})))
    (when-not (= (count args) (count arg-types))
      (throw (ex-info "ffi: wrong arity" {:ffi/error :arity :expected (count arg-types) :got (count args)})))
    (if (= name "hive_call")
      (php/-> (:ffi lib) (hive_call (first args) (second args)))
      (php/-> (:ffi lib) (hive_free (first args))))))

(defn string [ptr]
  (when ptr (php/:: \FFI (string ptr))))

(defn close [lib]
  (reset! (:closed lib) true)
  nil)
