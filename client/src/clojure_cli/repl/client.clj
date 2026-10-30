(ns clojure-cli.repl.client
  (:require
    [clojure-cli.repl.version-check] ;; keep first
    [clojure.edn :as edn]
    [clojure.string :as str]
    [clojure.tools.deps.config :as dc]
    [clojure-cli.repl.host :as host]
    [clojure-cli.repl.nrepl :as nrepl]
    [clojure-cli.repl.api.input :as input]
    [clojure-cli.repl.api.output :as output]
    [clojure-cli.repl.api.session :as session]
    [clojure-cli.repl.api.view :as view]
    [clojure-cli.repl.paredit :as paredit]
    [clojure-cli.repl.reader :as reader]
    [clojure-cli.repl.highlight :as highlight]
    [clojure-cli.repl.color :as color])
  (:import
    [org.jline.terminal Terminal$Signal Terminal$SignalHandler TerminalBuilder]
    [org.jline.reader Buffer Candidate Completer LineReader LineReaderBuilder Reference Widget EndOfFileException UserInterruptException]
    [org.jline.reader.impl LineReaderImpl]
    [org.jline.keymap KeyMap]
    [org.jline.utils AttributedString]))

(set! *warn-on-reflection* true)

(def doc-view (atom {:token nil :text nil}))

(defn hide-doc []
  (reset! doc-view {:token nil :text nil})
  (output/show-below nil))

(defn cursor-at-end?
  "True when nothing other than possible whitespace follows the cursor in the buffer."
  [^Buffer buf]
  (str/blank? (subs (.toString buf) (.cursor buf))))

(defn indent-or-accept
  "Returns a JLine widget for the Enter key. A complete buffer gets submitted
  otherwise write a new indented line. Paired braces always make a complete form
  so if active submitting requires the cursor be at the end."
  [^LineReader rdr paired?]
  (reify Widget
    (apply [_]
      (let [buf (.getBuffer rdr)
            line (.toString buf)
            ready-to-submit? (and (reader/complete? line)
                                  (if paired? (cursor-at-end? buf) true))]
        (if ready-to-submit?
          (do (hide-doc)
              (.callWidget rdr "accept-line"))
          (.write buf (str "\n" (apply str (repeat (reader/indent-column line (.cursor buf)) \space))))))
      true)))

(defn eof-or-delete
  "Returns a JLine widget for ctrl-d that ends input on an empty line.
   JLine's default binding leaves no way to exit the repl."
  [^LineReader rdr]
  (reify Widget
    (apply [_]
      (if (zero? (.length (.getBuffer rdr)))
        (throw (EndOfFileException.))
        (.callWidget rdr "delete-char"))
      true)))

(defn insert-pair [^LineReader rdr open close]
  (reify Widget
    (apply [_]
      (doto (.getBuffer rdr)
        (.write (str open close))
        (.move -1))
      true)))

(defn skip-or-insert
  "Returns a JLine widget for a closing brace that advances the cursor if
  the brace typed is the same."
  [^LineReader rdr close]
  (reify Widget
    (apply [_]
      (let [buf (.getBuffer rdr)]
        (if (= (.currChar buf) (int close))
          (.move buf 1)
          (.write buf (str close))))
      true)))

(defn delete-pair
  "Returns a JLine widget for backspace that removes both halves of an
   empty pair of braces."
  [^LineReader rdr]
  (reify Widget
    (apply [_]
      (let [buf (.getBuffer rdr)
            closer (reader/closer-of (char (.prevChar buf)))]
        (when (and closer (= (int closer) (.currChar buf)))
          (.delete buf))
        (.backspace buf))
      true)))

(defn bind-pairs
  "Bind each brace to its pairing widget in keymap."
  [^LineReader rdr ^KeyMap keymap]
  (let [widgets (.getWidgets rdr)]
    (doseq [[open close] reader/closer-of
            :let [open-name (str "insert-pair-" open)
                  close-name (str "skip-or-insert-" close)]]
      (.put widgets open-name (insert-pair rdr open close))
      (.put widgets close-name (skip-or-insert rdr close))
      (.bind keymap (Reference. open-name) (str open))
      (.bind keymap (Reference. close-name) (str close)))
    (.put widgets "delete-pair" (delete-pair rdr))
    (.bind keymap (Reference. "delete-pair") (KeyMap/del))))

(defn unbind-control-self-inserts
  "Unbind control keys that insert a literal control char.
   JLine seems to miscount these and it breaks redrawing."
  [^KeyMap keymap]
  (let [self-insert (.getBound keymap "a")]
    (doseq [c (range 0x20)
            :let [k (str (char c))]
            :when (= self-insert (.getBound keymap k))]
      (.unbind keymap k))))

(defn completer []
  (reify Completer
    (complete [_ _rdr line candidates]
      (let [word (.word line)
            prefix (subs word 0 (.wordCursor line))
            start (- (.cursor line) (.wordCursor line))
            src (.line line)
            context (str (subs src 0 start) "__prefix__" (subs src (+ start (count word))))]
        (when (seq prefix)
          (let [completions (:completions (nrepl/request @session/session {:op "completions" :prefix prefix :ns @session/current-ns :options {:context context}}))]
            (doseq [{:keys [candidate type]} completions]
              (.add candidates (Candidate. candidate candidate nil type nil nil false)))))))))

(defn build-reader ^LineReader [{:keys [editing-mode bracket-pairs]} history-file]
  (let [terminal (-> (TerminalBuilder/builder)
                     (.system true)
                     (.ffm false)
                     (.graphemeCluster false)
                     .build)
        rdr      (-> (LineReaderBuilder/builder)
                     (.terminal terminal)
                     (.parser (reader/clojure-parser))
                     (.completer (completer))
                     (.highlighter (highlight/clojure-highlighter))
                     (.variable LineReader/SECONDARY_PROMPT_PATTERN "%P ")
                     (.variable LineReader/HISTORY_FILE history-file)
                     .build)
        vi? (= :vi editing-mode)
        keymaps (.getKeyMaps rdr)]
    (.put (.getWidgets rdr) "indent-or-accept" (indent-or-accept rdr bracket-pairs))
    (.put (.getWidgets rdr) "eof-or-delete" (eof-or-delete rdr))
    (doseq [keymap-name (if vi? [LineReader/VIINS LineReader/VICMD] [LineReader/MAIN])]
      (let [^KeyMap keymap (.get keymaps keymap-name)]
        (.bind keymap (Reference. "indent-or-accept") "\r")
        (.bind keymap (Reference. "eof-or-delete") (KeyMap/ctrl \D))
        (when bracket-pairs (bind-pairs rdr keymap))))
    (when vi?
      (.put keymaps LineReader/MAIN (.get keymaps LineReader/VIINS)) ;; `main` is each line's starting keymap defaulted to emacs
      (unbind-control-self-inserts (.get keymaps LineReader/VIINS)))
    rdr))

(defn default-prompt []
  [{:text @session/current-ns :style {:fg :blue :bold true}}
   {:text " => "}])

(defn render-prompt ^String [prompt-fn]
  (.toAnsi (color/build-attrib-str (prompt-fn))))

(defn history-file
  "REPL history file, location is user configurable [:project|:user] under
   :history key, defaults to :user. Creates the parent dir if necessary."
  [lib config]
  (let [scope (if (= :project (:history config)) :project :user)
        f (dc/data-file scope lib "history")]
    (.mkdirs (.getParentFile f))
    f))

(defn eval-form
  "Widget evaluating the form at the cursor and printing the value above the prompt.
  User configurable under :eval-form-at-cursor"
  [^LineReader rdr]
  (input/widget
    (fn []
      (let [buf (.getBuffer rdr)]
        (when-let [code (reader/form-at-cursor (.toString buf) (.cursor buf))]
          (let [{:keys [value err]} (session/eval-code code)]
            (output/print-above [{:text (str "=> " (or value err) "\n")
                               :style {:faint true}}])))))))

(defn doc-preview [text cap]
  (let [lines (str/split-lines text)]
    (if (<= (count lines) cap)
      text
      (str (str/join "\n" (take cap lines)) "\n... doc key again for the full doc"))))

(defn show-preview
  "Preview the doc for the token below the user input. Height is capped to 25% of the screen"
  [token]
  (let [{:keys [doc]} (nrepl/request @session/session {:op "doc" :sym token :ns @session/current-ns})
        text (str/trim-newline (or doc ""))]
    (reset! doc-view {:token token :text text})
    (output/show-below [{:text (doc-preview text (quot (output/height) 4))
                      :style {:faint true}}])))

(defn doc-at-cursor
  "Widget previewing the doc for the token at the cursor.
  Sends the full doc to pager when the preview is already showing."
  [^LineReader rdr]
  (input/widget
    (fn []
      (let [buf (.getBuffer rdr)
            src (.toString buf)
            token (reader/token-at-cursor src (.cursor buf))
            previewing? (and (some? token) (= token (:token @doc-view)))
            symbol-token? (symbol? (try (edn/read-string token) (catch Exception _ nil)))]
        (cond
          previewing?   (do (output/page token (:text @doc-view)) (hide-doc))
          symbol-token? (show-preview token)
          :else         (hide-doc))
        (.callWidget rdr "redisplay")))))

(defn inspect-op [message]
  (edn/read-string (:view (nrepl/request @session/session message))))

(defn footer-text [{:keys [start total entries meta-action alt-view]}]
  (let [has-entries? (boolean (seq entries))]
    (str (when has-entries? (str (inc start) "-" (+ start (count entries)) " of " total "  "))
         (if has-entries? "←↓↑→/hjkl navigate" "←/h back")
         " · d def"
         (when meta-action (str " · m " meta-action))
         (when alt-view (str " · v " alt-view))
         " · q quit")))

(defn breadcrumb [path info cols]
  (let [gap "  "
        path-width (max 1 (- cols (count info) (count gap))) ;; info could be longer than the path
        path (if (> (count path) path-width)
               (str "…" (subs path (inc (- (count path) path-width))))
               path)]
    [{:text path :style {:fg :cyan :bold true}}
     {:text (str gap info) :style {:faint true}}]))

(defn body-rows [{:keys [leaf entries]} cursor]
  (if leaf
    (map (fn [leaf-line] [{:text leaf-line}]) (str/split-lines leaf))
    (map-indexed (fn [i entry] [{:text entry :style (when (= i cursor) {:inverse true})}]) entries)))

(defn inspector-lines [{:keys [path info header] :as view} cursor cols footer]
  (let [head [(breadcrumb path info cols) [{:text header :style {:bold true}}]]
        body (body-rows view cursor)
        tail [[{:text ""}] (or footer [{:text (footer-text view) :style {:faint true}}])]]
    (reduce into [head body tail])))

(defn inspector-render [{:keys [view cursor note naming]} {:keys [cols]}]
  (inspector-lines view cursor cols
                   (cond
                     naming (into [{:text "def as: " :style {:faint true}}] (view/field-segments naming true))
                     note [{:text note :style {:faint true}}])))

(defn naming-step [{:keys [naming] :as state} [tag :as tagged-vector]]
  (case tag
    :submit (if (seq (:text naming))
              (let [result (inspect-op {:op "inspect-def" :name (:text naming)})]
                (assoc state :view result :naming nil :note (or (:note result) (str "def'd " (:defd result)))))
              (assoc state :naming nil))
    :cancel (assoc state :naming nil)
    (assoc state :naming (view/field-step naming tagged-vector))))

(defn inspector-step [{:keys [view cursor naming] :as state} [tag :as tagged-vector]]
  (if naming
    (naming-step state tagged-vector)
    (let [n (count (:entries view))
          start (or (:start view) 0)
          total (or (:total view) 0)
          page (fn [delta] (inspect-op {:op "inspect-page" :delta delta}))
          show (fn [view cursor note] (assoc state :view view :cursor cursor :note note))]
      (case tag
        :down (cond
                (< (inc cursor) n) (show view (inc cursor) nil)
                (< (+ start n) total) (show (page 1) 0 nil)
                :else (show view cursor nil))
        :up (cond
              (pos? cursor) (show view (dec cursor) nil)
              (pos? start) (let [prev (page -1)] (show prev (dec (count (:entries prev))) nil))
              :else (show view cursor nil))
        :in (if (pos? n)
              (show (inspect-op {:op "inspect-in" :idx (+ start cursor)}) 0 nil)
              (show view cursor nil))
        :out (let [new-view (inspect-op {:op "inspect-out"})]
               (show new-view (:cursor new-view 0) nil))
        :page-down (show (page 1) 0 nil)
        :page-up (show (page -1) 0 nil)
        :meta (let [new-view (inspect-op {:op "inspect-toggle-meta" :cursor cursor})]
                (show new-view (:cursor new-view 0) (:note new-view)))
        :view (let [new-view (inspect-op {:op "inspect-toggle-table"})]
                (show new-view cursor (:note new-view)))
        :def (assoc state :naming {:text "" :cursor 0} :note nil)
        :quit (view/close nil)
        state))))

(def inspector-bindings
  {:up ["<up>" "k"]
   :down ["<down>" "j"]
   :in ["<right>" "l" "RET"]
   :out ["<left>" "h"]
   :page-down ["SPC" "C-d"]
   :page-up ["b" "C-u"]
   :def ["d"]
   :meta ["m"]
   :view ["v"]
   :quit ["q"]})

(defn inspect []
  (input/widget
    (fn []
      (let [rows (max 1 (- (output/height) 5))]
        (view/run {:init {:view (inspect-op {:op "inspect-start" :rows rows :cols (output/width)})
                          :cursor 0}
                   :bindings #(if (:naming %) view/field-bindings inspector-bindings)
                   :render inspector-render
                   :step inspector-step})))))

(defn auto-require
  "Requires libspecs in ns-name on the server.
   Prints the error if a libspec fails to load."
  [ns-name libspecs]
  (when (seq libspecs)
    (when-let [error (:error (nrepl/request @session/session {:op "auto-require" :libspecs (pr-str libspecs) :ns ns-name}))]
      (println "clojure-cli.repl: :auto-require failed:" error))))

(defn enter-ns [ns-name libspecs]
  (when (and ns-name (not= ns-name @session/current-ns))
    (reset! session/current-ns ns-name)
    (auto-require ns-name libspecs)))

(defn align [code column width]
  (str/replace code
               (re-pattern (str "\n {0," (dec column) "}"))
               (str "\n" (apply str (repeat width \space)))))

(defn prompt-in [prompt-fn ns-name]
  (let [own-ns @session/current-ns]
    (reset! session/current-ns (or ns-name own-ns)) ; load-file doesn't have a ns
    (try (vec (prompt-fn))
         (finally (reset! session/current-ns own-ns)))))

(defn print-echo [{:keys [code column] ns-name :ns} prompt-fn]
  (let [prompt (prompt-in prompt-fn ns-name)
        width (.columnLength ^AttributedString (last (.columnSplitLength (color/build-attrib-str prompt) Integer/MAX_VALUE)))]
    (output/print-above (conj prompt {:text (align code (or column 1) width) :style {:faint true}}))))

(defn refresh-prompt [response ^LineReaderImpl rdr prompt-fn libspecs follow-ns?]
  (reset! session/last-response response)
  (when follow-ns? (enter-ns (:ns response) libspecs))
  (.setPrompt rdr (render-prompt prompt-fn))
  (.redisplay rdr))

(defn show-reply [evals {:keys [eval-id code out err value status] :as reply} rdr prompt-fn libspecs follow-ns? echo-code?]
  (when (and code echo-code?) (print-echo reply prompt-fn))
  (when-let [text (or out err value)] (output/print-above [{:text (str/trim-newline text)}]))
  (let [merged (merge (get evals eval-id) reply)]
    (if (some #{"eval-done"} status)
      (do (refresh-prompt merged rdr prompt-fn libspecs follow-ns?)
          (dissoc evals eval-id))
      (assoc evals eval-id merged))))

(defn watch-evals
  "Runs on its own thread since the main thread is waiting for input.
   Continues to run until the connection is closed.
   Replies are collected until each eval is done."
  [port session-id rdr prompt-fn libspecs follow-ns? echo-code?]
  (future
    (reduce (fn [evals reply]
              (try (show-reply evals reply rdr prompt-fn libspecs follow-ns? echo-code?)
                   (catch Throwable e
                     (output/print-above [{:text (str "clojure-cli.repl: watch: " (ex-message e))}])
                     evals)))
            {}
            (nrepl/watch port session-id))))

(defn -main [& args]
  (let [config (host/load-config 'org.clojure/clojure-cli.repl)
        prompt-fn (or (host/resolve-prompt config) default-prompt)
        port (Integer/parseInt (str/trim (or (first args) (slurp ".nrepl-port"))))
        {:keys [session session-id]} (nrepl/connect port)
        libspecs (:auto-require config)
        rdr (build-reader config (history-file 'org.clojure/clojure-cli.repl config))]
    (reset! output/reader rdr)
    (reset! session/session session)
    (when-let [keyseq (:eval-form-at-cursor config)]
      (input/bind-key rdr (input/key-sequence keyseq) (eval-form rdr)))
    (when-let [keyseq (:doc-at-cursor config)]
      (input/bind-key rdr (input/key-sequence keyseq) (doc-at-cursor rdr)))
    (when-let [keyseq (:inspect config)]
      (input/bind-key rdr (input/key-sequence keyseq) (inspect)))
    (paredit/install config rdr)
    (host/apply-keybindings config rdr)
    ;; ctrl-c during an eval outside of .readLine needs to interrupt the server
    (.handle (.getTerminal rdr) Terminal$Signal/INT
             (reify Terminal$SignalHandler
               (handle [_ _sig]
                 (nrepl/interrupt session))))
    (println "connected to nREPL on" port)
    (watch-evals port session-id rdr prompt-fn libspecs (:follow-editor-ns config) (:echo-editor-code config true))
    (auto-require @session/current-ns libspecs)
    (loop []
      (let [line (try (.readLine rdr (render-prompt prompt-fn))
                      (catch UserInterruptException _ "") ; ctrl-c
                      (catch EndOfFileException _ nil))] ; ctrl-d
        (when line
          (when-not (str/blank? line)
            (let [resp (nrepl/eval-code session line @session/current-ns)]
              (reset! session/last-response resp)
              (enter-ns (:ns resp) libspecs)))
          (recur))))
    ;; jline and the nrepl client leave non-daemon threads behind
    (.close (.getTerminal rdr))
    (System/exit 0)))
