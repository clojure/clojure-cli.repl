(ns clojure-cli.repl.server
  (:require
    [clojure.data.json :as json]
    [clojure.edn :as edn]
    [clojure.java.io :as io]
    [clojure.java.shell :as sh]
    [clojure.main :as main]
    [clojure.string :as str]
    [clojure.tools.deps.config :as dc]
    [nrepl.config :as nrepl-config]
    [nrepl.middleware :as middleware]
    [nrepl.middleware.completion :as completion]
    [nrepl.misc :refer [response-for]]
    [nrepl.server :as server]
    [nrepl.transport :as transport]
    [clojure-cli.repl.hooks :as hooks]
    [clojure-cli.repl.inspect :as inspect]
    [clojure-cli.repl.watch :as watch]))

(set! *warn-on-reflection* true)

(def dynamic-vars
  '{:warn-on-reflection   clojure.core/*warn-on-reflection*
    :print-meta           clojure.core/*print-meta*
    :print-length         clojure.core/*print-length*
    :print-level          clojure.core/*print-level*
    :print-namespace-maps clojure.core/*print-namespace-maps*
    :unchecked-math       clojure.core/*unchecked-math*
    :assert               clojure.core/*assert*
    :compile-path         clojure.core/*compile-path*})

(defn configured-dynamic-vars [config]
  (reduce-kv (fn [m k sym]
               (if (contains? config k)
                 (assoc m sym (config k))
                 m))
             {}
             dynamic-vars))

(def clojuredocs-index
  "Fully qualified var name to its clojuredocs entry saved to the user data dir on first use."
  (delay
    (try
      (let [f (dc/data-file :user 'org.clojure/clojure-cli.repl "clojuredocs-export.json")]
        (when-not (.isFile f)
          (.mkdirs (.getParentFile f))
          (spit f (slurp "https://clojuredocs.org/clojuredocs-export.json")))
        (into {}
              (map (fn [v] [(str (:ns v) "/" (:name v))
                            (update v :arglists (fn [arglists] (mapv #(str "[" % "]") arglists)))]))
              (:vars (json/read-str (slurp f) :key-fn keyword))))
      (catch Throwable _ nil))))

(defn clojuredocs-examples [fq]
  (when-let [examples (seq (:examples (get @clojuredocs-index fq)))]
    (str "== " fq "\n\n"
         (str/join "\n\n" (map-indexed (fn [i e] (str "= example " (inc i) "\n" (:body e))) examples)))))

(defn doc-block [fq-name arglists doc]
  (str/join "\n" (remove str/blank? [fq-name (str/join " " arglists) doc])))

(defn resolved [sym]
  (try (ns-resolve *ns* sym) (catch Throwable _ nil)))

(defn clojuredocs-doc [sym]
  (let [fq (if-let [{:keys [ns name]} (some-> (resolved sym) meta)]
             (str ns "/" name)
             (str "clojure.core/" sym))]
    (when-let [{:keys [arglists doc]} (get @clojuredocs-index fq)]
      (str (doc-block fq arglists doc) "\n\n" (clojuredocs-examples fq)))))

(defn var-doc [sym]
  (when-let [{:keys [ns name arglists doc]} (some-> (resolved sym) meta)]
    (doc-block (str ns "/" name) arglists doc)))

(defn java-doc [sym]
  (try (with-out-str ((requiring-resolve 'clojure.java.doc.api/javadoc-fn) (str sym) nil))
       (catch Throwable _ nil)))

(defn doc-for [token ns-name]
  (binding [*ns* (the-ns (symbol ns-name))]
    (let [sym (symbol token)]
      (or (clojuredocs-doc sym)
          (var-doc sym)
          (java-doc sym)
          (str "No doc for " sym)))))

(defn doc-middleware [handler]
  (fn [{:keys [op sym ns transport] :as msg}]
    (if (= op "doc")
      (transport/send transport (response-for msg :doc (doc-for sym ns) :status ["done"]))
      (handler msg))))

(middleware/set-descriptor! #'doc-middleware
  {:requires #{}
   :expects #{}
   :handles {"doc" {}}})

(defn auto-require [libspecs ns-name]
  (binding [*ns* (the-ns (symbol ns-name))]
    (try (apply require (edn/read-string libspecs))
         nil
         (catch Throwable e (ex-message e)))))

(defn auto-require-middleware [handler]
  (fn [{:keys [op libspecs ns transport] :as msg}]
    (if (= op "auto-require")
      (let [error (auto-require libspecs ns)]
        (transport/send transport
                        (if error
                          (response-for msg :error error :status ["done"])
                          (response-for msg :status ["done"]))))
      (handler msg))))

(middleware/set-descriptor! #'auto-require-middleware
  {:requires #{}
   :expects #{}
   :handles {"auto-require" {}}})

(defn session-dynamic-vars [session]
  (reduce-kv (fn [values k sym]
               (assoc values k (get @session (resolve sym))))
             {}
             dynamic-vars))

(defn set-session-dynamic-vars [session values]
  (doseq [[k value] (select-keys values (keys dynamic-vars))]
    (swap! session assoc (resolve (dynamic-vars k)) value)))

(defn dynamic-vars-middleware [handler]
  (fn [{:keys [op session values transport] :as msg}]
    (if (= op "dynamic-vars")
      (do (set-session-dynamic-vars session (edn/read-string values))
          (transport/send transport (response-for msg :values (pr-str (session-dynamic-vars session)) :status ["done"])))
      (handler msg))))

(middleware/set-descriptor! #'dynamic-vars-middleware
  {:requires #{"clone"}
   :expects #{}
   :handles {"dynamic-vars" {}}})

(defn resolve-middleware
  "Resolves a middleware symbol to a seq of vars. A symbol with ^:optional
  resolves to none when its namespace or var is not found.
  Adds a default nREPL descriptor when the var has none."
  [sym]
  (let [v (if (:optional (meta sym))
            (try (requiring-resolve sym)
                 (catch java.io.FileNotFoundException _ nil))
            (or (requiring-resolve sym)
                (throw (ex-info (str ":middleware var not found: " sym) {:middleware sym}))))]
    (when v
      (if (sequential? @v)
        (mapcat resolve-middleware @v)
        (do (when-not (:nrepl.middleware/descriptor (meta v))
              (middleware/set-descriptor! v {:requires #{#'watch/middleware} :expects #{"eval"} :handles {}}))
            [v])))))

(defn install-compliment []
  (when-let [completions (try (requiring-resolve 'compliment.core/completions)
                              (catch Throwable _ nil))]
    (alter-var-root #'completion/*complete-fn*
                    (constantly (fn [prefix ns options]
                                  (completions prefix (assoc options :ns ns)))))))

(defn run-init [sym]
  (let [init (or (requiring-resolve sym)
                 (throw (ex-info (str "clojure-cli.repl: :init var not found: " sym) {:init sym})))]
    (try (init)
         (catch Throwable e (println "clojure-cli.repl: :init failed:" (ex-message e))))))

(def launcher-middleware (atom []))

(def middleware-handler (atom nil))

(defn build-handler [middleware]
  (let [extra (mapcat resolve-middleware (into (vec middleware) @launcher-middleware))]
    (apply server/default-handler
           #'hooks/middleware
           #'doc-middleware
           #'auto-require-middleware
           #'dynamic-vars-middleware
           #'inspect/middleware
           #'watch/middleware
           extra)))

(defn install-middleware []
  (try
    (reset! middleware-handler (build-handler (:middleware (dc/config 'org.clojure/clojure-cli.repl))))
    {:status ["done"]}
    (catch Throwable e
      {:error (ex-message e) :status ["done"]})))

(defn handler [{:keys [op transport] :as msg}]
  (if (= op "middleware")
    (transport/send transport (response-for msg (install-middleware)))
    (@middleware-handler msg)))

(defn start [{:keys [middleware port init] :as config} launcher-symbols]
  (when-let [vars (not-empty (configured-dynamic-vars config))]
    (alter-var-root #'nrepl-config/config assoc :dynamic-vars vars))
  (hooks/install config)
  (install-compliment)
  (binding [*ns* (the-ns 'user)]
    (apply require main/repl-requires))
  (when init (run-init init))
  (reset! launcher-middleware launcher-symbols)
  (reset! middleware-handler (build-handler middleware))
  (let [srv (server/start-server :port (or port 0) :handler handler)]
    (spit ".nrepl-port" (str (:port srv)))
    srv))

(defn stop [srv]
  (server/stop-server srv)
  (io/delete-file ".nrepl-port" :silently))

(defn cli-classpath
  "CP for the configs deps.edn -Srepro excludes global ~/.clojure/deps.edn"
  [location lib]
  (when (.isFile (dc/data-file location lib "deps.edn"))
    (let [dir (dc/data-dir location lib)
          {:keys [exit out err]} (sh/sh "clojure" "-Srepro" "-A:clojure-cli.repl/server" "-Spath" :dir (str dir))]
      (if (zero? exit)
        (str/trim out)
        (println "clojure-cli.repl: could not resolve deps.edn in" (str dir) "-" (str/trim err))))))

(defn classpath-files [^java.io.File dir ^String cp]
  (map #(.toFile (.resolve (.toPath dir) ^String %))
       (.split cp java.io.File/pathSeparator)))

(defn config-classpath [location lib]
  (when-let [cp (cli-classpath location lib)]
    (classpath-files (dc/data-dir location lib) cp)))

(defn load-config
  "Puts the config classpath on a DynamicClassLoader installed as the thread's
   context loader, with its tagged literals. A new loader is required because
   the app loader cannot be extended. Returns the config map."
  [lib]
  (let [entries (distinct (mapcat #(config-classpath % lib) [:project :user]))]
    (when (seq entries)
      (let [thread (Thread/currentThread)
            loader (clojure.lang.DynamicClassLoader. (.getContextClassLoader thread))]
        (doseq [^java.io.File f entries]
          (.addURL loader (.toURL (.toURI f))))
        (.setContextClassLoader thread loader)
        (when (.isBound clojure.lang.Compiler/LOADER)
          (.set clojure.lang.Compiler/LOADER loader))
        (#'clojure.core/load-data-readers))))
  (dc/config lib))

(defn ignore-interrupt
  "Make the server ignore ctrl-c. The spawned client shares the server's process
   group, so a terminal ctrl-c reaches both. The server must not exit while the
   client is still using the server."
  []
  (sun.misc.Signal/handle
    (sun.misc.Signal. "INT")
    (reify sun.misc.SignalHandler
      (handle [_ _sig] nil))))

(defn client-deps []
  (if-let [client-root (System/getProperty "clojure-cli.repl.client-root")]
    {'clojure-cli.repl/client {:local/root client-root}}
    (let [version (with-open [rdr (io/reader (io/resource "META-INF/maven/io.github.clojure/clojure-cli.repl-server/pom.properties"))]
                    (.getProperty (doto (java.util.Properties.) (.load rdr)) "version"))]
      {'io.github.clojure/clojure-cli.repl-client {:mvn/version version}})))

(defn spawn-client
  "Run the client in its own JVM so its deps stay off the server's classpath."
  ^Process [port]
  (let [^java.util.List cmd ["clojure" "-Sdeps"
                             (pr-str {:aliases {:attach {:replace-paths []
                                                         :replace-deps (client-deps)
                                                         :jvm-opts ["--enable-native-access=ALL-UNNAMED"]
                                                         :main-opts ["-m" "clojure-cli.repl.client"]}}})
                             "-M:attach" (str port)]]
    (-> (ProcessBuilder. cmd)
        .inheritIO
        .start)))

(defn check-clojure-version []
  (when (< (:minor *clojure-version*) 10)
    (println "clojure-cli.repl requires Clojure 1.10 or later, started with" (clojure-version))
    (System/exit 1)))

(defn -main [& args]
  (check-clojure-version)
  (let [repl? (= "repl" (first args))
        launcher-symbols (mapv symbol (if repl? (rest args) args))
        srv (start (load-config 'org.clojure/clojure-cli.repl) launcher-symbols)]
    (.addShutdownHook (Runtime/getRuntime)
                      (Thread. ^Runnable (fn [] (stop srv)))) ;; on shutdown remove .nrepl-port
    (println "nREPL server started on port" (:port srv))
    (if repl?
      (do
        (ignore-interrupt)
        (.waitFor (spawn-client (:port srv)))
        (System/exit 0))
      @(promise))))
