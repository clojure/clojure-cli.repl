(ns clojure-cli.repl.hooks
  (:require
    [clojure.edn :as edn]
    [clojure.main :as main]
    [nrepl.middleware :refer [set-descriptor!]]
    [nrepl.middleware.caught :as caught]
    [nrepl.middleware.print :as print]
    [nrepl.misc :refer [response-for]]
    [nrepl.transport :as transport]))

(set! *warn-on-reflection* true)

(def default-eval eval)
(def default-print print/*print-fn*)
(def default-caught main/repl-caught)

(def evaluator (atom nil))
(def printer (atom nil))
(def catcher (atom nil))

(defn hooked-eval [form] (@evaluator form))
(defn hooked-print [value writer options] (@printer value writer options))
(defn hooked-caught [throwable] (@catcher throwable))

(defn resolve-hook [key sym]
  (or (requiring-resolve sym)
      (throw (ex-info (str key " var not found: " sym) {key sym}))))

(defn install [{:keys [eval-hook print-hook caught-hook]}]
  (let [new-evaluator (when eval-hook ((resolve-hook :eval-hook eval-hook) default-eval))
        new-printer (when print-hook ((resolve-hook :print-hook print-hook) default-print))
        new-catcher (when caught-hook ((resolve-hook :caught-hook caught-hook) default-caught))]
    (reset! evaluator new-evaluator)
    (reset! printer new-printer)
    (reset! catcher new-catcher)))

(defn install-error [values]
  (try
    (install (edn/read-string values))
    nil
    (catch Throwable e
      (ex-message e))))

(defn middleware [handler]
  (fn [{:keys [op values transport] :as msg}]
    (case op
      "eval" (handler (cond-> msg
                        @evaluator (assoc :eval (str `hooked-eval))
                        @printer (assoc ::print/print (str `hooked-print))
                        @catcher (assoc ::caught/caught (str `hooked-caught))))
      "hooks" (let [error (install-error values)]
                (transport/send transport
                                (if error
                                  (response-for msg :error error :status ["done"])
                                  (response-for msg :status ["done"]))))
      (handler msg))))

;; Order the middleware after session resolution and before the nrepl eval handler
(set-descriptor! #'middleware
  {:requires #{"clone"} :expects #{"eval"} :handles {"hooks" {}}})
