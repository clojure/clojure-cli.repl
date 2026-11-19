(ns clojure-cli.repl.host
  (:require
    [clojure.java.shell :as sh]
    [clojure.string :as str]
    [clojure.tools.deps.config :as dc]
    [clojure-cli.repl.api.input :as input]
    [clojure-cli.repl.config :as config])
  (:import
    [org.jline.reader LineReader]))

(set! *warn-on-reflection* true)

(defn cli-classpath
  "CP for the config's deps.edn -Srepro excludes global ~/.clojure/deps.edn"
  [location lib]
  (when (.isFile (dc/data-file location lib "deps.edn"))
    (let [dir (dc/data-dir location lib)
          {:keys [exit out err]} (sh/sh "clojure" "-Srepro" "-A:clojure-cli.repl/client" "-Spath" :dir (str dir))]
      (if (zero? exit)
        (str/trim out)
        (println "clojure-cli.repl: could not resolve deps.edn in" (str dir) "-" (str/trim err))))))

(defn classpath-files [^java.io.File dir ^String cp]
  (map #(.toFile (.resolve (.toPath dir) ^String %))
       (.split cp java.io.File/pathSeparator)))

(defn config-classpath [location lib]
  (when-let [cp (cli-classpath location lib)]
    (classpath-files (dc/data-dir location lib) cp)))

(defn add-to-classpath [files]
  (let [thread (Thread/currentThread)
        loader (clojure.lang.DynamicClassLoader. (.getContextClassLoader thread))]
    (doseq [^java.io.File file files]
      (.addURL loader (.toURL (.toURI file))))
    (.setContextClassLoader thread loader)))

(defn load-config
  "Puts the config classpath on the classpath of the current thread. Returns the config map."
  [lib]
  (let [entries (distinct (mapcat #(config-classpath % lib) [:project :user]))]
    (when (seq entries)
      (add-to-classpath entries)))
  (dc/config lib))

(defn resolve-prompt
  "Resolves the configured :prompt var, or nil when none is configured."
  [config]
  (when-let [prompt (:prompt config)]
    (or (requiring-resolve prompt)
        (throw (ex-info (str ":prompt var not found: " prompt) {:prompt prompt})))))

(defn remove-user-commands [^LineReader reader]
  (let [built-in-names (set (map (fn [config-key] (str (symbol config-key))) config/command-keys))
        widgets (.getWidgets reader)
        user-command? (fn [[command-name widget]]
                        (let [command? (contains? (meta widget) ::input/command)
                              built-in? (contains? built-in-names command-name)]
                          (and command? (not built-in?))))
        user-commands (filterv user-command? widgets)]
    (doseq [[command-name] user-commands]
      (input/set-command-key reader command-name nil)
      (.remove widgets command-name))))

(defn apply-keybindings
  [config reader]
  (input/unbind-keys)
  (remove-user-commands reader)
  (when-let [keybindings (:keybindings config)]
    (if-let [f (requiring-resolve keybindings)]
      (f reader)
      (throw (ex-info (str ":keybindings var not found: " keybindings) {:keybindings keybindings})))))
