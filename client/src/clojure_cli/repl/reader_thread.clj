(ns clojure-cli.repl.reader-thread
  (:import
    [java.util.concurrent LinkedBlockingQueue]))

(set! *warn-on-reflection* true)

(def thread (atom nil))

(def reading? (atom false))

(def ^LinkedBlockingQueue views (LinkedBlockingQueue.))

(defn view-waiting? []
  (not (.isEmpty views)))

(defn next-view []
  (.poll views))

(defn call-away-from-prompt [view]
  (let [in-key-binding? @reading?]
    (reset! reading? false)
    (try (view)
         (finally
           (reset! reading? in-key-binding?)
           (when (and in-key-binding? (view-waiting?))
             (.interrupt (Thread/currentThread)))))))

(defn call [view]
  (let [^Thread reader-thread @thread
        other-thread? (and reader-thread (not= reader-thread (Thread/currentThread)))]
    (if other-thread?
      (let [result (promise)]
        (.put views #(deliver result (try {:value (view)} (catch Throwable error {:error error}))))
        (when @reading? (.interrupt reader-thread))
        (let [{:keys [value error]} @result]
          (if error (throw error) value)))
      (call-away-from-prompt view))))
