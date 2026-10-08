(ns hive-cabi.ffi.clojureclr
  "ClojureCLR NativeLibrary bridge for the hive-cabi/v1 two-symbol contract."
  (:import [System IntPtr Type]
           [System.Runtime.InteropServices NativeLibrary Marshal]
           [System.Reflection.Emit AssemblyBuilder AssemblyBuilderAccess]
           [System.Reflection AssemblyName TypeAttributes MethodAttributes CallingConventions MethodImplAttributes]))

(defn- delegate-class [name parameters result]
  (let [assembly (AssemblyBuilder/DefineDynamicAssembly (AssemblyName. "HiveCabiDelegates") AssemblyBuilderAccess/Run)
        module (.DefineDynamicModule assembly "HiveCabi")
        attrs (System.Enum/ToObject TypeAttributes
                (int (bit-or (int TypeAttributes/Public) (int TypeAttributes/Sealed))))
        builder (.DefineType module name attrs System.MulticastDelegate)
        ctor (.DefineConstructor builder MethodAttributes/Public CallingConventions/Standard
                   (into-array Type [Object IntPtr]))
        method (.DefineMethod builder "Invoke" MethodAttributes/Public
                   result (into-array Type parameters))]
    (.SetImplementationFlags ctor System.Reflection.MethodImplAttributes/Runtime)
    (.SetImplementationFlags method System.Reflection.MethodImplAttributes/Runtime)
    (.CreateType builder)))

(defn open [path]
  (try
    {:handle (NativeLibrary/Load path) :closed (atom false)}
    (catch System.Exception error
      (throw (ex-info (str "ffi: cannot open " path ": " (.Message error))
                      {:ffi/error :open :path path :reason (.Message error)} error)))))

(defn close [lib]
  (when (when-not @(:closed lib) (reset! (:closed lib) true))
    (NativeLibrary/Free (:handle lib)))
  nil)

(defn- native-symbol [lib name]
  (try
    (NativeLibrary/GetExport (:handle lib) name)
    (catch System.Exception error
      (throw (ex-info (str "ffi: missing symbol " name)
                      {:ffi/error :symbol :symbol name} error)))))

(defn function [lib name arg-types ret-type]
  (let [kind (cond
               (and (= arg-types [:string :string]) (= ret-type :pointer)) :call
               (and (= arg-types [:pointer]) (= ret-type :void)) :free
               :else (throw (ex-info "ffi: unsupported signature"
                                     {:ffi/error :signature :args arg-types :return ret-type})))
        pointer (native-symbol lib name)
        delegate-type (delegate-class (str "Hive" (if (= kind :call) "Call" "Free") (gensym))
                        (if (= kind :call) [IntPtr IntPtr] [IntPtr])
                        (if (= kind :call) IntPtr System.Void))
        delegate (Marshal/GetDelegateForFunctionPointer pointer delegate-type)]
    (fn [& args]
      (when @(:closed lib)
        (throw (ex-info "ffi: library closed" {:ffi/error :closed})))
      (when-not (= (count args) (count arg-types))
        (throw (ex-info "ffi: wrong arity" {:ffi/error :arity :expected (count arg-types) :got (count args)})))
      (case kind
        :call (let [p (Marshal/StringToCoTaskMemUTF8 (first args))
                    q (Marshal/StringToCoTaskMemUTF8 (second args))]
                (try
                  (let [result (.DynamicInvoke delegate (object-array [p q]))]
                    (.ToInt64 result))
                  (finally
                    (Marshal/FreeCoTaskMem p)
                    (Marshal/FreeCoTaskMem q))))
        :free (.DynamicInvoke delegate (object-array [(IntPtr. (long (first args)))]))))))

(defn string [ptr]
  (when (and ptr (not (zero? ptr)))
    (Marshal/PtrToStringUTF8 (IntPtr. (long ptr)))))
