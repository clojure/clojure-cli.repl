(ns clojure-cli.repl.api.session
  (:require
    [nrepl.core :as nrepl]))

(set! *warn-on-reflection* true)

(def current-ns
  "Atom holding the current namespace based on eval response."
  (atom "user"))

(def last-response
  "Atom holding the last eval's nREPL response."
  (atom nil))

(def session
  "Atom holding the running nREPL client session."
  (atom nil))

(defn eval-code
  "Evaluate `code` on the server and return the merged nREPL response
  for the caller to display."
  [code]
  (reduce (fn [acc {:keys [out err] :as res}]
            (cond-> (merge acc res)
              out (assoc :out (str (:out acc) out))
              err (assoc :err (str (:err acc) err))))
          {}
          (nrepl/message @session {:op "eval" :code code :ns @current-ns})))
