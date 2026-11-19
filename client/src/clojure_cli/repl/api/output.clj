(ns clojure-cli.repl.api.output
  (:require
    [clojure-cli.repl.color :as color])
  (:import
    [org.jline.builtins Less Source Source$InputStreamSource]
    [org.jline.reader LineReader]
    [org.jline.terminal Terminal]
    [org.jline.utils InfoCmp$Capability]))

(set! *warn-on-reflection* true)

(def reader
  "Atom holding the running JLine LineReader."
  (atom nil))

(defn terminal
  "The running JLine Terminal."
  ^Terminal []
  (.getTerminal ^LineReader @reader))

(def ^:private held-prints
  "Atom holding the segments that wait while a view has the screen"
  (atom nil))

(defn width [] (.getWidth (terminal)))

(defn height [] (.getHeight (terminal)))

(defn print-above
  "Print a vector of {:text :style} segments above the input line, without
   disturbing in-progress input."
  [segments]
  (let [held (swap! held-prints #(when % (conj % segments)))]
    (when-not held
      (.printAbove ^LineReader @reader (color/build-attrib-str segments)))))

(defn hold-prints [f]
  (reset! held-prints [])
  (let [printed (java.io.StringWriter.)]
    (try (binding [*out* printed] (f))
         (finally
           (let [[held] (reset-vals! held-prints nil)]
             (run! print-above held)
             (print (str printed))
             (flush))))))

(defn show-below
  "Show segments in a pane directly below the input line.
  Cleared by passing nil"
  [segments]
  (let [field (.getDeclaredField org.jline.reader.impl.LineReaderImpl "post")]
    (.setAccessible field true)
    (.set field @reader
          (when segments
            (reify java.util.function.Supplier
              (get [_] (color/build-attrib-str segments)))))))

(defn page
  "Show text in full screen less proivded by JLine. q returns to the repl."
  [title ^String text]
  (let [t (terminal)
        less (Less. t (.toPath (java.io.File. ".")))
        source (Source$InputStreamSource.
                 (java.io.ByteArrayInputStream. (.getBytes text "UTF-8"))
                 false title)]
    (^[Source/1] Less/.run less (into-array Source [source]))
    (.puts t InfoCmp$Capability/keypad_xmit (into-array Object []))
    (.flush (.writer t))))
