(ns clojure-cli.repl.api.view
  (:require
    [clojure.string :as str]
    [clojure-cli.repl.api.input :as input]
    [clojure-cli.repl.api.output :as output]
    [clojure-cli.repl.api.view.button :as button]
    [clojure-cli.repl.api.view.canvas :as canvas]
    [clojure-cli.repl.api.view.checkbox :as checkbox]
    [clojure-cli.repl.api.view.field :as field]
    [clojure-cli.repl.api.view.filter-list :as filter-list]
    [clojure-cli.repl.api.view.help :as help]
    [clojure-cli.repl.api.view.layout :as layout]
    [clojure-cli.repl.api.view.list :as list]
    [clojure-cli.repl.api.view.progress :as progress]
    [clojure-cli.repl.api.view.select :as select]
    [clojure-cli.repl.api.view.spinner :as spinner]
    [clojure-cli.repl.api.view.table :as table]
    [clojure-cli.repl.api.view.tabs :as tabs]
    [clojure-cli.repl.api.view.text-area :as text-area]
    [clojure-cli.repl.api.view.tree :as tree]
    [clojure-cli.repl.api.view.viewport :as viewport]
    [clojure-cli.repl.color :as color]
    [clojure-cli.repl.reader-thread :as reader-thread])
  (:import
    [java.io File IOException]
    [java.util ArrayList List]
    [java.util.concurrent BlockingQueue]
    [org.jline.keymap BindingReader KeyMap]
    [org.jline.terminal Terminal]
    [org.jline.utils AttributedString Display InfoCmp$Capability]))

(set! *warn-on-reflection* true)

(def ^:private ^:dynamic *screen* nil)

(defn close [value]
  (reduced value))

(def ^:private built-in-widgets
  {:list list/widget
   :viewport viewport/widget
   :field field/widget
   :filter-list filter-list/widget
   :checkbox checkbox/widget
   :button button/widget
   :select select/widget
   :tabs tabs/widget
   :table table/widget
   :text-area text-area/widget
   :tree tree/widget
   :progress progress/widget
   :spinner spinner/widget
   :canvas canvas/widget
   :help help/widget})

(defn ^:private widget-of [[tag :as widget-node]]
  (let [user-widget? (map? tag)
        no-render? (and user-widget? (not (ifn? (:render tag))))
        built-in (built-in-widgets tag)]
    (cond
      no-render? (throw (ex-info "clojure-cli.repl: widget has no :render function" {:node widget-node}))
      user-widget? tag
      built-in built-in
      :else (throw (ex-info (str "clojure-cli.repl: unknown layout node " (pr-str tag)) {:node widget-node})))))

(defn ^:private faint-border-unless-focused [focused-path [_ {:keys [border] pane-path :state-path} :as widget-node]]
  (let [pane-not-focused? (and pane-path (not= pane-path focused-path))]
    (if (and border pane-not-focused?)
      (update-in widget-node [1 :border :style] #(merge {:faint true} %))
      widget-node)))

(defn ^:private widget-state [state {:keys [state-path]}]
  (when state-path
    (get-in state state-path)))

(defn ^:private focusable-panes [node size]
  (let [with-node-parts (fn [{[_ options content :as widget-node] :node :as widget}]
                          (assoc widget :widget (widget-of widget-node) :options options :content content))
        pane? (fn [widget] (:state-path (:options widget)))
        panes (filter pane? (map with-node-parts (layout/widgets node size)))]
    (vec (remove :covered panes))))

(defn ^:private focused-pane [panes focus]
  (let [bad-focus? (and (some? focus) (not (sequential? focus)))
        shared-start (fn [{:keys [options]}]
                       (count (take-while true? (map = focus (:state-path options)))))]
    (if bad-focus?
      (throw (ex-info (str "clojure-cli.repl: :focus must be a vector, got " (pr-str focus)) {:focus focus}))
      (first (sort-by shared-start > panes)))))

(defn ^:private run-bindings [panes]
  (let [move-focus [[::next-pane ["TAB"] "focus"]
                    [::previous-pane ["<backtab>"] "focus"]]
        help [[::help ["?"] "help"]]]
    (if (> (count panes) 1)
      (into move-focus help)
      help)))

(defn ^:private checked-bindings [bindings]
  (let [tags (map first bindings)
        repeated (fn [values] (some (fn [[value n]] (when (> n 1) value)) (frequencies values)))
        bad-keys-tag (some (fn [[tag key-strings]] (when-not (sequential? key-strings) tag)) bindings)
        reserved-tag (some #{:char :paste :tick :resize} tags)
        repeated-tag (repeated tags)
        repeated-key (when-not bad-keys-tag (repeated (mapcat second bindings)))]
    (cond
      bad-keys-tag (throw (ex-info (str "clojure-cli.repl: the key strings of " bad-keys-tag " must be a vector") {:tag bad-keys-tag}))
      reserved-tag (throw (ex-info (str "clojure-cli.repl: " reserved-tag " is reserved and cannot be bound") {:tag reserved-tag}))
      repeated-tag (throw (ex-info (str "clojure-cli.repl: " repeated-tag " is bound more than once") {:tag repeated-tag}))
      repeated-key (throw (ex-info (str "clojure-cli.repl: key " (pr-str repeated-key) " is bound more than once") {:key repeated-key}))
      :else bindings)))

(defn ^:private typed-char [^String key-string]
  (let [space? (= key-string "SPC")
        one-code-point? (= 1 (.codePointCount key-string 0 (count key-string)))
        printable? (and one-code-point? (not (Character/isISOControl (.codePointAt key-string 0))))]
    (cond
      space? " "
      printable? key-string)))

(defn ^:private pane-overlay [view-node state {:keys [widget options content size]}]
  (let [widget-overlay (:overlay widget)
        [overlay-options top] (when widget-overlay
                                (widget-overlay (widget-state state options) options content size))]
    (when top
      [:overlay (assoc overlay-options :below (:state-path options)) view-node top])))

(defn ^:private frame [{view-bindings :bindings view-render :render} state size]
  (let [view-node (view-render state size)
        focused-before-scroll (focused-pane (focusable-panes view-node size) (:focus state))
        overlay-node (pane-overlay view-node state focused-before-scroll)
        node (layout/with-focus (or overlay-node view-node) (:state-path (:options focused-before-scroll)))
        panes (focusable-panes node size)
        {:keys [widget options content] :as focused} (focused-pane panes (:focus state))
        pane-bindings (when-let [bindings (:bindings widget)]
                        (bindings (widget-state state options) options content (:size focused)))
        state-bindings (if (fn? view-bindings) (view-bindings state) view-bindings)
        bindings-of {:view (checked-bindings (if overlay-node [] state-bindings))
                     :pane (checked-bindings pane-bindings)
                     :run (run-bindings panes)}
        lowest-priority-first [:run :pane :view]
        display-order [:pane :view :run]
        key-owners (into {} (for [owner lowest-priority-first
                                  [tag key-strings] (bindings-of owner)
                                  key-string key-strings]
                              [key-string [owner tag]]))
        taken-as-text? (fn [key-string] (and (:takes-text widget) (typed-char key-string)))
        shown-key? (fn [owner tag key-string]
                     (and (= [owner tag] (key-owners key-string))
                          (not (taken-as-text? key-string))))
        shown-bindings (vec (for [owner display-order
                                  [tag key-strings description] (bindings-of owner)
                                  :let [shown-keys (filterv #(shown-key? owner tag %) key-strings)]
                                  :when (seq shown-keys)]
                              [tag shown-keys description]))]
    {:node node
     :panes panes
     :focused focused
     :key-owners key-owners
     :bindings shown-bindings}))

(defn ^:private frame-rows [state size {:keys [node focused bindings]}]
  (let [focused-path (:state-path (:options focused))
        render-widget (fn [[_ options content :as widget-node] widget-size]
                        (let [widget-render (:render (widget-of widget-node))
                              focused? (and (some? focused-path) (= focused-path (:state-path options)))
                              render-options (assoc options :bindings bindings :focused focused?)
                              rows (widget-render (widget-state state options) render-options content widget-size)
                              bad-rows? (and (some? rows) (not (sequential? rows)))]
                          (if bad-rows?
                            (throw (ex-info (str "clojure-cli.repl: :render of a widget must return rows, got " (pr-str rows)) {:node widget-node}))
                            rows)))]
    (layout/render (layout/update-widgets node #(faint-border-unless-focused focused-path %)) size render-widget)))

(defn ^:private key-target [{:keys [focused key-owners]} key-string]
  (let [printable-char (typed-char key-string)
        taken-as-text? (and printable-char (:takes-text (:widget focused)))
        [owner tag] (key-owners key-string)]
    (cond
      taken-as-text? [:pane [:char printable-char]]
      owner [owner [tag]]
      printable-char [:view [:char printable-char]])))

(defn ^:private step-each [view-step state tagged-vectors]
  (reduce (fn [view-state tagged-vector]
            (let [stepped (view-step view-state tagged-vector)
                  closed? (reduced? stepped)]
              (if closed? (reduced stepped) stepped)))
          state
          tagged-vectors))

(defn ^:private pane-step [view-step state {:keys [widget options content size]} event]
  (let [{:keys [step reports]} widget
        before (widget-state state options)
        after (if step (step before options content size event) before)
        reported (when reports (reports before after options content size event))
        tagged-vectors (for [[tag-key value] reported
                             :let [tag (get options tag-key)]
                             :when tag]
                         [tag value])
        stepped (if step (assoc-in state (:state-path options) after) state)]
    (step-each view-step stepped tagged-vectors)))

(defn ^:private focus-pane-after [state panes focused]
  (let [pane-after (second (drop-while #(not (identical? % focused)) (cycle panes)))]
    (assoc state :focus (:state-path (:options pane-after)))))

(defn ^:private frame-next-state [{:keys [step]} state {:keys [panes focused] :as view-frame} [tag value :as event]]
  (case tag
    :key (let [[owner [target-tag :as tagged-vector]] (key-target view-frame value)]
           (case owner
             :view (step state tagged-vector)
             :pane (pane-step step state focused tagged-vector)
             :run (case target-tag
                    ::next-pane (focus-pane-after state panes focused)
                    ::previous-pane (focus-pane-after state (rseq panes) focused)
                    ::help state)
             state))
    :paste (let [taken-as-text? (:takes-text (:widget focused))]
             (if taken-as-text?
               (pane-step step state focused event)
               (step state event)))
    ::events (step-each step state value)
    (step state event)))

(defn ^:private help-view-def [view-def state]
  {:bindings [[:close ["?" "q" "ESC"] "close"]]
   :step (fn [help-state [tag]]
           (if (= tag :close) (close nil) help-state))
   :render (fn [_ size]
             (let [view-frame (frame view-def state size)]
               [:overlay {:rows {:percent 80} :cols {:percent 60}}
                [:rows {} (frame-rows state size view-frame)]
                [:viewport {:border {:title "Keys"} :state-path [:keys]} (help/rows (:bindings view-frame))]]))})

(defn ^:private puts [^Terminal term capability]
  (.puts term capability (into-array Object [])))

(defn ^:private screen-line ^AttributedString [cols segments]
  (let [s (color/build-attrib-str (conj (vec segments) {:text "\n"}))]
    (if (> (.columnLength s) cols)
      (.columnSubSequence s 0 cols)
      s)))

(defn ^:private terminal-size [^Terminal term]
  (let [size (.getSize term)]
    {:rows (.getRows size) :cols (.getColumns size)}))

(defn ^:private draw [{:keys [^Display display]} screen-rows {:keys [rows cols]}]
  (.resize display rows cols)
  (.update display (mapv #(screen-line cols %) (take rows screen-rows)) -1))

(def ^:private paste-start "\u001b[200~") ; equivalent to LineReaderImpl/BRACKETED_PASTE_BEGIN

(def ^:private paste-end "\u001b[201~") ; equivalent to LineReaderImpl/BRACKETED_PASTE_END

(defn ^:private jline-keymap [key-strings ambiguous-timeout]
  (let [keymap (KeyMap.)]
    (doseq [key-string key-strings]
      (.bind keymap key-string ^CharSequence (input/key-sequence key-string)))
    (.bind keymap ::paste ^CharSequence paste-start)
    (.setUnicode keymap ::nomatch)
    (.setNomatch keymap ::nomatch)
    (.setAmbiguousTimeout keymap ambiguous-timeout)
    keymap))

(defn ^:private key-event [bound-key-string typed]
  (cond
    (not= bound-key-string ::nomatch) [:key bound-key-string]
    (typed-char typed) [:key typed]
    :else nil))

(defn ^:private char-ready? [^BindingReader binding-reader timeout]
  (not (neg? (.peekCharacter binding-reader timeout))))

(def ^:private key-sequence-timeout 10)

(defn ^:private discard-ready-chars [^BindingReader binding-reader]
  (while (char-ready? binding-reader key-sequence-timeout)
    (.readCharacter binding-reader)))

(defn ^:private read-paste [^BindingReader binding-reader]
  (let [text (-> (.readStringUntil binding-reader paste-end)
                 (str/replace #"\r\n?" "\n")
                 (str/replace "\t" " "))
        control-char? (fn [character]
                        (and (Character/isISOControl (char character)) (not= character \newline)))]
    (apply str (remove control-char? text))))

(defn ^:private read-keys [^BindingReader binding-reader key-strings timeout]
  (when (char-ready? binding-reader timeout)
    (let [escape (input/key-sequence "ESC")
          escape-first? (= (int (first escape)) (.peekCharacter binding-reader key-sequence-timeout))
          ambiguous-timeout (if escape-first? key-sequence-timeout KeyMap/DEFAULT_AMBIGUOUS_TIMEOUT)
          bound-key-string (.readBinding binding-reader (jline-keymap key-strings ambiguous-timeout))
          typed (.getLastBinding binding-reader)
          paste? (= bound-key-string ::paste)
          unbound-sequence? (and (= escape typed) (char-ready? binding-reader key-sequence-timeout))]
      (cond
        paste? [:paste (read-paste binding-reader)]
        unbound-sequence? (discard-ready-chars binding-reader)
        :else (key-event bound-key-string typed)))))

(defn ^:private drain-events [^BlockingQueue events]
  (let [drained (ArrayList.)]
    (when events (.drainTo events drained))
    (vec drained)))

(defn ^:private next-event [{:keys [term binding-reader]} key-strings size tick-at events]
  (loop []
    (let [now (System/currentTimeMillis)
          new-size (terminal-size term)
          drained (drain-events events)
          events-drained? (seq drained)
          longest-wait (if events 50 250)
          timeout (min longest-wait (- tick-at now))]
      (cond
        (reader-thread/view-waiting?) [::view-waiting]
        events-drained? [::events drained]
        (not= new-size size) [:resize new-size]
        (>= now tick-at) [:tick now]
        :else (or (read-keys binding-reader key-strings timeout)
                  (recur))))))

(defn ^:private next-tick [tick-at ms now]
  (let [due (+ tick-at ms)]
    (if (> due now) due (+ now ms))))

(def ^:private no-tick Long/MAX_VALUE)

(defn ^:private schedule-tick [tick-at ms [tag value]]
  (cond
    (nil? ms) no-tick
    (= tick-at no-tick) (+ (System/currentTimeMillis) ms)
    (= tag :tick) (next-tick tick-at ms value)
    :else tick-at))

(defn ^:private run-view [{:keys [term ^Display display] :as screen} {:keys [init interval events] :or {init {} interval (constantly nil)} :as view-def}]
  (let [size (terminal-size term)]
    (loop [state (if (fn? init) (init size) init)
           size size
           tick-at (schedule-tick no-tick (interval state) nil)]
      (let [view-frame (frame view-def state size)
            drawn-rows (frame-rows state size view-frame)]
        (draw screen drawn-rows size)
        (let [[tag value :as event] (next-event screen (keys (:key-owners view-frame)) size tick-at events)
              resized? (= tag :resize)
              view-arrived? (= tag ::view-waiting)
              help-key? (and (= tag :key) (= [:run [::help]] (key-target view-frame value)))
              next-state (cond
                           view-arrived? (close nil)
                           help-key? (do (run-view screen (help-view-def view-def state)) state)
                           :else (binding [*screen* (assoc screen :drawn-rows drawn-rows)]
                                   (frame-next-state view-def state view-frame event)))
              next-size (if resized? value size)]
          (when resized? (.clear display))
          (if (reduced? next-state)
            @next-state
            (recur next-state next-size (schedule-tick tick-at (interval next-state) event))))))))

(defn ^:private enter-alternate-screen [term]
  (puts term InfoCmp$Capability/enter_ca_mode)
  (puts term InfoCmp$Capability/clear_screen)
  (puts term InfoCmp$Capability/cursor_invisible))

(defn ^:private exit-alternate-screen [^Terminal term]
  (puts term InfoCmp$Capability/cursor_normal)
  (puts term InfoCmp$Capability/exit_ca_mode)
  (.flush (.writer term)))

(defn ^:private run-on-new-screen [view-def]
  (let [term (output/terminal)
        screen {:term term
                :display (Display. term true)
                :binding-reader (BindingReader. (.reader term))}]
    (enter-alternate-screen term)
    (try
      (binding [*screen* screen]
        (run-view screen view-def))
      (finally
        (exit-alternate-screen term)))))

(defn ^:private above-rows [{:keys [overlay render] :as view-def} rows]
  (let [render-above (fn [state size] [:overlay overlay [:rows {} rows] (render state size)])]
    (if overlay (assoc view-def :render render-above) view-def)))

(defn run
  "Runs a view full screen. Returns the value given to close. view-def is a map:
   :init     the optional first state or a function of the size returning it
   :bindings a vector of [tag key-strings description] vectors or a function of the state returning one
   :interval an optional function of the state returning the milliseconds between ticks
   :events   an optional java.util.concurrent.BlockingQueue of tagged vectors for :step
   :render   a function of the state and the size returning a layout node
   :step     a function of the state and a tagged vector returning the next state or (close value)
   :overlay  optional overlay options, for a dialog above the running view"
  [view-def]
  (if *screen*
    (run-view *screen* (above-rows view-def (:drawn-rows *screen*)))
    (reader-thread/call
      (fn [] (output/hold-prints #(run-on-new-screen view-def))))))

(defn ^:private run-editor [^List command]
  (try
    (let [process (.start (.inheritIO (ProcessBuilder. command)))]
      (zero? (.waitFor process)))
    (catch IOException _
      false)))

(defn edit-file
  "Opens the file at path in $VISUAL, $EDITOR or vi.
  Returns true when the editor exits with no error."
  [path]
  (let [{:keys [term ^Display display]} *screen*
        editor (or (System/getenv "VISUAL") (System/getenv "EDITOR") "vi")
        command (conj (str/split editor #"\s+") path)]
    (exit-alternate-screen term)
    (let [succeeded? (run-editor command)]
      (enter-alternate-screen term)
      (puts term InfoCmp$Capability/keypad_xmit)
      (.clear display)
      succeeded?)))

(defn edit-text
  "Opens text in $VISUAL, $EDITOR or vi. Returns the edited text. options is a map:
   :extension of the temporary file, \"txt\" by default"
  ([text]
   (edit-text text nil))
  ([text options]
   (let [extension (:extension options "txt")
         file (File/createTempFile "edit-text" (str "." extension))]
     (spit file text)
     (let [succeeded? (edit-file (.getPath file))
           edited (slurp file)]
       (.delete file)
       (if succeeded? edited text)))))

(defn dialog
  "Shows text and buttons above the running view. Returns the label of the pressed button,
   or nil after ESC. options is a map:
   :title   of the border
   :buttons a vector of labels or {:label :style} maps, [\"OK\"] by default"
  ([text]
   (dialog text nil))
  ([text options]
   (let [lines (str/split-lines text)
         buttons (map #(if (map? %) % {:label %}) (:buttons options ["OK"]))
         labels (set (map :label buttons))
         button-cols (fn [{:keys [label]}] (+ 5 (layout/text-width label)))
         button-node (fn [{:keys [label style] :as button}]
                       [:button {:length (button-cols button) :state-path [label] :press-tag label :style style} label])
         text-cols (reduce max 0 (map layout/text-width lines))
         all-button-cols (reduce + (map button-cols buttons))
         title-cols (+ 2 (layout/text-width (str (:title options))))
         inside-cols (max text-cols all-button-cols title-cols)]
     (run {:overlay {:rows {:length (+ 4 (count lines))} :cols {:length (+ 2 inside-cols)}}
           :bindings [[::cancel ["ESC"] "cancel"]]
           :step (fn [state [tag]]
                   (let [cancelled? (= tag ::cancel)
                         pressed? (contains? labels tag)]
                     (cond
                       cancelled? (close nil)
                       pressed? (close tag)
                       :else state)))
           :render (fn [_ _]
                     [:vertical {:border {:title (:title options)}}
                      [:rows {} (mapv (fn [line] [{:text line}]) lines)]
                      (into [:horizontal {:length 1}] (map button-node buttons))])}))))
