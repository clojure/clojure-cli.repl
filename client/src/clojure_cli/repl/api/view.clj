(ns clojure-cli.repl.api.view
  (:require
    [clojure-cli.repl.api.input :as input]
    [clojure-cli.repl.api.output :as output]
    [clojure-cli.repl.color :as color])
  (:import
    [org.jline.keymap BindingReader KeyMap]
    [org.jline.terminal Terminal]
    [org.jline.utils AttributedString Display InfoCmp$Capability NonBlockingReader]))

(set! *warn-on-reflection* true)

(def ^:private ^:dynamic *screen* nil)

(defn close [value]
  (reduced value))

(defn ^:private puts [^Terminal term capability]
  (.puts term capability (into-array Object [])))

(defn ^:private screen-line ^AttributedString [cols segments]
  (let [s (color/build-attrib-str (conj (vec segments) {:text "\n"}))]
    (if (> (.columnLength s) cols)
      (.columnSubSequence s 0 cols)
      s)))

(defn ^:private draw [{:keys [^Terminal term ^Display display]} render state]
  (let [size (.getSize term)
        rows (.getRows size)
        cols (.getColumns size)]
    (.resize display rows cols)
    (.update display (mapv #(screen-line cols %) (take rows (render state {:rows rows :cols cols}))) -1)))

(defn ^:private redraw-on-resize [{:keys [^Terminal term ^BindingReader binding-reader] :as screen} render state]
  (loop [size (.getSize term)]
    (when (= NonBlockingReader/READ_EXPIRED (.peekCharacter binding-reader 250))
      (let [new-size (.getSize term)]
        (when (not= size new-size)
          (draw screen render state))
        (recur new-size)))))

(def ^:private reserved-tags #{:char :tick :resize})

(defn ^:private jline-keymap [bindings]
  (let [keymap (KeyMap.)]
    (doseq [[tag key-strings] bindings
            key-string key-strings]
      (when (reserved-tags tag)
        (throw (ex-info (str "clojure-cli.repl: " tag " is reserved and cannot be bound") {:tag tag})))
      (.bind keymap tag ^CharSequence (input/key-sequence key-string)))
    (.setUnicode keymap ::nomatch)
    (.setNomatch keymap ::nomatch)
    keymap))

(defn ^:private tagged-vector [tag ^String typed]
  (let [unbound? (= tag ::nomatch)
        printable? (and (= 1 (count typed)) (not (Character/isISOControl (.charAt typed 0))))]
    (cond
      (and unbound? printable?) [:char (.charAt typed 0)]
      unbound? ::nomatch
      :else [tag])))

(defn ^:private run-view [{:keys [^BindingReader binding-reader] :as screen} {:keys [init bindings render step]}]
  (loop [state init]
    (draw screen render state)
    (redraw-on-resize screen render state)
    (let [tag (.readBinding binding-reader (jline-keymap (bindings state)))
          tagged (tagged-vector tag (.getLastBinding binding-reader))]
      (if (= tagged ::nomatch)
        (recur state)
        (let [next-state (step state tagged)]
          (if (reduced? next-state)
            @next-state
            (recur next-state)))))))

(defn run
  "Runs the view map full screen. Returns the value given to close.
   view map:
   :init     Starting state
   :bindings A function of the state returning a map of tag to key strings.
             Tags are passed to :step as [tag] when their key is pressed.
             The tags :char, :tick and :resize are reserved.
   :render   A function of the state and {:rows n :cols n} returning rows.
             Each row is a vector of segments.
   :step     A function of the state and a tagged vector returning the next
             state, or (close value) to end the view. An unbound printable key
             gives [:char c] so a view can take text input."
  [view]
  (if *screen*
    (run-view *screen* view)
    (let [term (output/terminal)
          screen {:term term
                  :display (Display. term true)
                  :binding-reader (BindingReader. (.reader term))}]
      (puts term InfoCmp$Capability/enter_ca_mode)
      (puts term InfoCmp$Capability/clear_screen) ; Display starts in top-left, moves cursor there
      (puts term InfoCmp$Capability/cursor_invisible)
      (try
        (binding [*screen* screen]
          (run-view screen view))
        (finally
          (puts term InfoCmp$Capability/cursor_normal)
          (puts term InfoCmp$Capability/exit_ca_mode)
          (.flush (.writer term)))))))

(def field-bindings
  {:left ["<left>" "C-b"]
   :right ["<right>" "C-f"]
   :home ["<home>" "C-a"]
   :end ["<end>" "C-e"]
   :backspace ["DEL" "C-h"]
   :delete ["C-d"]
   :kill ["C-k"]
   :submit ["RET"]
   :cancel ["ESC"]
   :next ["TAB"]})

(defn field-step [{:keys [text cursor] :as field} [tag typed-char]]
  (let [before (subs text 0 cursor)
        after (subs text cursor)]
    (case tag
      :char (assoc field :text (str before typed-char after) :cursor (inc cursor))
      :left (assoc field :cursor (max 0 (dec cursor)))
      :right (assoc field :cursor (min (count text) (inc cursor)))
      :home (assoc field :cursor 0)
      :end (assoc field :cursor (count text))
      :backspace (let [new-cursor (max 0 (dec cursor))]
                   (assoc field :text (str (subs before 0 new-cursor) after) :cursor new-cursor))
      :delete (assoc field :text (str before (subs after (min 1 (count after)))))
      :kill (assoc field :text before)
      field)))

(defn field-segments [{:keys [text cursor]} focused?]
  (if focused?
    (let [padded (str text " ")]
      [{:text (subs padded 0 cursor)}
       {:text (subs padded cursor (inc cursor)) :style {:inverse true}}
       {:text (subs padded (inc cursor))}])
    [{:text text}]))
