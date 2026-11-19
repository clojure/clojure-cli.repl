(ns clojure-cli.repl.nrepl
  (:require
    [nrepl.core :as nrepl]
    [nrepl.transport :as transport]))

(set! *warn-on-reflection* true)

(defn render [{:keys [out err value]}]
  (when out (print out) (flush))
  (when err (binding [*out* *err*] (print err) (flush)))
  (when value (println value)))

(defn eval-code [session code ns-name]
  (reduce (fn [acc res]
            (render res)
            (merge acc res))
          {}
          (nrepl/message session {:op "eval" :code code :ns ns-name})))

(defn request [session message]
  (reduce merge {} (nrepl/message session message)))

(defn load-source [session file]
  (let [code (pr-str (list 'load-string (slurp file)))
        response (request session {:op "eval" :code code})]
    (when (:ex response)
      (throw (ex-info (:err response) {})))))

(defn install-hooks [session config]
  (let [hooks (select-keys config [:eval-hook :print-hook :caught-hook])
        response (request session {:op "hooks" :values (pr-str hooks)})]
    (when-let [error (:error response)]
      (throw (ex-info error {})))))

(defn install-middleware [session]
  (let [response (request session {:op "middleware"})]
    (when-let [error (:error response)]
      (throw (ex-info error {})))))

(defn interrupt [session]
  (nrepl/message session {:op "interrupt"}))

(defn watch [port session-id]
  (nrepl/message (nrepl/client (nrepl/connect :port port) Long/MAX_VALUE)
                 {:op "watch" :session session-id}))

(defn create-missing-ns [{ns-name :ns}]
  (let [ns-sym (some-> ns-name symbol)]
    (when (and ns-sym (not (find-ns ns-sym)))
      (binding [*ns* (create-ns ns-sym)]
        (refer-clojure)))))

(defn reporting-transport [editor-transport on-response]
  (reify transport/Transport
    (recv [_] (transport/recv editor-transport))
    (recv [_ timeout] (transport/recv editor-transport timeout))
    (send [this response]
      (transport/send editor-transport response)
      (on-response response)
      this)))

(defn serve [port on-eval on-response]
  (let [handler ((requiring-resolve 'nrepl.server/default-handler))
        editor-eval? (fn [{:keys [op file]}] (and file (#{"eval" "load-file"} op)))
        with-report (fn [msg]
                      (create-missing-ns msg)
                      (on-eval msg)
                      (update msg :transport reporting-transport on-response))
        reporting-handler (fn [msg] (handler (if (editor-eval? msg) (with-report msg) msg)))]
    ((requiring-resolve 'nrepl.server/start-server) :port port :handler reporting-handler)))

(defn connect [port]
  (let [conn (nrepl/connect :port port)
        client (nrepl/client conn Long/MAX_VALUE)
        session-id (nrepl/new-session client)]
    {:conn conn
     :session (nrepl/client-session client :session session-id)
     :session-id session-id}))
