(ns clojure-cli.repl.client
  (:require
    [clojure-cli.repl.version-check] ;; keep first
    [clojure.edn :as edn]
    [clojure.java.io :as io]
    [clojure.string :as str]
    [clojure.tools.deps.config :as dc]
    [clojure-cli.repl.command-browser :as command-browser]
    [clojure-cli.repl.config :as config]
    [clojure-cli.repl.config-editor :as config-editor]
    [clojure-cli.repl.host :as host]
    [clojure-cli.repl.inspector :as inspector]
    [clojure-cli.repl.nrepl :as nrepl]
    [clojure-cli.repl.api.input :as input]
    [clojure-cli.repl.api.output :as output]
    [clojure-cli.repl.api.session :as session]
    [clojure-cli.repl.paredit :as paredit]
    [clojure-cli.repl.reader :as reader]
    [clojure-cli.repl.reader-thread :as reader-thread]
    [clojure-cli.repl.highlight :as highlight]
    [clojure-cli.repl.color :as color])
  (:import
    [org.jline.terminal Terminal$Signal Terminal$SignalHandler TerminalBuilder]
    [org.jline.reader Buffer Candidate Completer LineReader LineReaderBuilder Reference Widget EndOfFileException UserInterruptException]
    [org.jline.reader.impl LineReaderImpl]
    [org.jline.keymap KeyMap]
    [org.jline.utils AttributedString InfoCmp$Capability]))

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
  [^LineReader rdr]
  (reify Widget
    (apply [_]
      (let [buf (.getBuffer rdr)
            line (.toString buf)
            paired? (:bracket-pairs @config/config)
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
      (let [buf (.getBuffer rdr)]
        (if (:bracket-pairs @config/config)
          (doto buf
            (.write (str open close))
            (.move -1))
          (.write buf (str open))))
      true)))

(defn skip-or-insert
  "Returns a JLine widget for a closing brace that advances the cursor if
  the brace typed is the same."
  [^LineReader rdr close]
  (reify Widget
    (apply [_]
      (let [buf (.getBuffer rdr)
            paired? (:bracket-pairs @config/config)
            skip? (and paired? (= (.currChar buf) (int close)))]
        (if skip?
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
            paired? (:bracket-pairs @config/config)
            closer (reader/closer-of (char (.prevChar buf)))]
        (when (and paired? closer (= (int closer) (.currChar buf)))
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

(defn set-editing-mode [^LineReader rdr editing-mode]
  (let [keymaps (.getKeyMaps rdr)
        keymap-name (if (= :vi editing-mode) LineReader/VIINS LineReader/EMACS)]
    (.put keymaps LineReader/MAIN (.get keymaps keymap-name))))

(defn build-reader ^LineReader [{:keys [editing-mode]} history-file]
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
        keymaps (.getKeyMaps rdr)]
    (.put (.getWidgets rdr) "indent-or-accept" (indent-or-accept rdr))
    (.put (.getWidgets rdr) "eof-or-delete" (eof-or-delete rdr))
    (doseq [keymap-name [LineReader/EMACS LineReader/VIINS LineReader/VICMD]]
      (let [^KeyMap keymap (.get keymaps keymap-name)]
        (.bind keymap (Reference. "indent-or-accept") "\r")
        (.bind keymap (Reference. "eof-or-delete") (KeyMap/ctrl \D))))
    (bind-pairs rdr (.get keymaps LineReader/EMACS))
    (bind-pairs rdr (.get keymaps LineReader/VIINS))
    (unbind-control-self-inserts (.get keymaps LineReader/VIINS))
    (set-editing-mode rdr editing-mode)
    rdr))

(defn default-prompt []
  [{:text @session/current-ns :style {:fg :blue :bold true}}
   {:text " => "}])

(defn prompt-segments []
  (try
    (let [prompt-fn (or (host/resolve-prompt @config/config) default-prompt)]
      (vec (prompt-fn)))
    (catch Exception e
      (let [error {:text (str "[:prompt failed: " (ex-message e) "] ") :style {:fg :red}}]
        (into [error] (default-prompt))))))

(defn render-prompt ^String []
  (.toAnsi (color/build-attrib-str (prompt-segments))))

(defn history-file
  "REPL history file, location is user configurable [:project|:user] under
   :history key, defaults to :user. Creates the parent dir if necessary."
  [lib config]
  (let [scope (if (= :project (:history config)) :project :user)
        f (dc/data-file scope lib "history")]
    (.mkdirs (.getParentFile f))
    f))

(defn set-history-file [^LineReader rdr config]
  (let [history (.getHistory rdr)]
    (.save history)
    (.setVariable rdr LineReader/HISTORY_FILE (history-file 'org.clojure/clojure-cli.repl config))
    (.load history)))

(defn eval-form-at-cursor
  "Evaluates the form at the cursor and prints the value above the prompt.
  User configurable under :eval-form-at-cursor"
  [^LineReader rdr]
  (let [buf (.getBuffer rdr)]
    (when-let [code (reader/form-at-cursor (.toString buf) (.cursor buf))]
      (let [{:keys [value err]} (session/eval-code code)]
        (output/print-above [{:text (str "=> " (or value err) "\n")
                              :style {:faint true}}])))))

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
  "Previews the doc for the token at the cursor.
  Sends the full doc to pager when the preview is already showing."
  [^LineReader rdr]
  (let [buf (.getBuffer rdr)
        src (.toString buf)
        token (reader/token-at-cursor src (.cursor buf))
        previewing? (and (some? token) (= token (:token @doc-view)))
        symbol-token? (symbol? (try (edn/read-string token) (catch Exception _ nil)))]
    (cond
      previewing?   (do (output/page token (:text @doc-view)) (hide-doc))
      symbol-token? (show-preview token)
      :else         (hide-doc))
    (.callWidget rdr "redisplay")))

(defn auto-require
  "Requires the configured libspecs in ns-name on the server.
   Prints the error if a libspec fails to load."
  [ns-name]
  (let [libspecs (:auto-require @config/config)]
    (when (seq libspecs)
      (when-let [error (:error (nrepl/request @session/session {:op "auto-require" :libspecs (pr-str libspecs) :ns ns-name}))]
        (output/print-above [{:text (str "clojure-cli.repl: :auto-require failed: " error)}])))))

(defn enter-ns [ns-name]
  (when (and ns-name (not= ns-name @session/current-ns))
    (reset! session/current-ns ns-name)
    (auto-require ns-name)))

(defn align [code column width]
  (str/replace code
               (re-pattern (str "\n {0," (dec column) "}"))
               (str "\n" (apply str (repeat width \space)))))

(defn prompt-in [ns-name]
  (let [own-ns @session/current-ns]
    (reset! session/current-ns (or ns-name own-ns)) ; load-file doesn't have a ns
    (try (prompt-segments)
         (finally (reset! session/current-ns own-ns)))))

(defn print-echo [{:keys [code column] ns-name :ns}]
  (let [prompt (prompt-in ns-name)
        width (.columnLength ^AttributedString (last (.columnSplitLength (color/build-attrib-str prompt) Integer/MAX_VALUE)))]
    (output/print-above (conj prompt {:text (align code (or column 1) width) :style {:faint true}}))))

(defn refresh-prompt [response ^LineReaderImpl rdr]
  (reset! session/last-response response)
  (when (:follow-editor-ns @config/config) (enter-ns (:ns response)))
  (when @reader-thread/reading?
    (.setPrompt rdr (render-prompt))
    (.redisplay rdr)))

(defn print-reply-text [{:keys [out err value]}]
  (when-let [text (or out err value)]
    (output/print-above [{:text (str/trim-newline text)}])))

(defn project-relative-path [path]
  (let [dir (.toPath (io/file (System/getProperty "user.dir")))
        file (.toPath (io/file path))]
    (str (if (.startsWith file dir) (.relativize dir file) file))))

(defn print-client-eval-echo [{:keys [op file-path] :as eval-msg}]
  (let [load-file-code (str "(load-file " (pr-str (some-> file-path project-relative-path)) ")")
        echo-msg (if (= op "load-file") (assoc eval-msg :code load-file-code) eval-msg)]
    (print-echo echo-msg)))

(defn show-reply [evals {:keys [eval-id code status] :as reply} rdr]
  (when (and code (:echo-editor-code @config/config)) (print-echo reply))
  (print-reply-text reply)
  (let [merged (merge (get evals eval-id) reply)]
    (if (some #{"eval-done"} status)
      (do (refresh-prompt merged rdr)
          (dissoc evals eval-id))
      (assoc evals eval-id merged))))

(defn watch-evals
  "Runs on its own thread since the main thread is waiting for input.
   Continues to run until the connection is closed.
   Replies are collected until each eval is done."
  [port session-id rdr]
  (future
    (reduce (fn [evals reply]
              (try (show-reply evals reply rdr)
                   (catch Throwable e
                     (output/print-above [{:text (str "clojure-cli.repl: watch: " (ex-message e))}])
                     evals)))
            {}
            (nrepl/watch port session-id))))

(defn read-prompt [^LineReader rdr partial-line]
  (reset! reader-thread/reading? true)
  (try
    (if-let [view (reader-thread/next-view)]
      {:view view :partial-line partial-line}
      (try {:line (^[String String Character String] LineReader/.readLine
                   rdr (render-prompt) nil nil partial-line)}
           (catch UserInterruptException e ; ctrl-c, or a view interrupted the read
             (if-let [view (reader-thread/next-view)]
               {:view view :partial-line (.getPartialLine e)}
               {:line ""}))
           (catch EndOfFileException _ nil))) ; ctrl-d
    (finally
      (reset! reader-thread/reading? false))))

(defn call-in-raw-mode [^LineReader rdr f]
  (let [term (.getTerminal rdr)
        attributes (.enterRawMode term)]
    (.puts term InfoCmp$Capability/keypad_xmit (object-array 0))
    (try (f)
         (finally (.setAttributes term attributes)))))

(defn start-client-server [client-port]
  (try
    (nrepl/serve client-port
                 (fn [eval-msg] (when (:echo-editor-code @config/config) (print-client-eval-echo eval-msg)))
                 print-reply-text)
    (println "client nREPL server started on port" client-port)
    (catch java.net.BindException _
      (println "client nREPL server not started, port" client-port "is in use"))))

(defn eval-line [session line]
  (let [resp (nrepl/eval-code session line @session/current-ns)]
    (reset! session/last-response resp)
    (enter-ns (:ns resp))))

(defn set-config [file-config]
  (reset! config/config (merge config/defaults file-config)))

(defn bind-keys [rdr config]
  (let [command-name (fn [config-key] (str (symbol config-key)))
        key-string (fn [config-key] (get config config-key))]
    (run! input/key-sequence (keep key-string config/command-keys)) ;; throw on invalid key string
    (doseq [config-key config/command-keys]
      (input/set-command-key rdr (command-name config-key) nil))
    (set-editing-mode rdr (:editing-mode config))
    (doseq [config-key config/command-keys]
      (input/set-command-key rdr (command-name config-key) (key-string config-key)))
    (host/apply-keybindings config rdr)))

(defn apply-config-files [^LineReaderImpl rdr]
  (let [config (merge config/defaults (dc/config 'org.clojure/clojure-cli.repl))
        middleware-changed? (not= (:middleware config) (:middleware @config/config))]
    (nrepl/install-hooks @session/session config)
    (when middleware-changed?
      (nrepl/install-middleware @session/session))
    (bind-keys rdr config)
    (reset! config/config config)
    (set-history-file rdr config)
    (nrepl/request @session/session {:op "dynamic-vars" :values (pr-str config)})
    (auto-require @session/current-ns)
    (.setPrompt rdr (render-prompt))))

(defn cause-message [e]
  (let [cause (ex-cause e)]
    (if cause
      (str (ex-message e) " " (ex-message cause))
      (ex-message e))))

(defn reload-config [rdr]
  (let [message (try
                  (apply-config-files rdr)
                  "config reloaded"
                  (catch Exception e
                    (str "config not reloaded: " (cause-message e))))]
    (output/print-above [{:text (str "clojure-cli.repl: " message)}])))

(defn edit-config [^LineReaderImpl rdr]
  (if (config-editor/show)
    (reload-config rdr)
    (.setPrompt rdr (render-prompt))))

(defn -main [& args]
  (let [config (set-config (host/load-config 'org.clojure/clojure-cli.repl))
        port (Integer/parseInt (str/trim (or (first args) (slurp ".nrepl-port"))))
        {:keys [session session-id]} (nrepl/connect port)
        rdr (build-reader config (history-file 'org.clojure/clojure-cli.repl config))]
    (reset! output/reader rdr)
    (reset! session/session session)
    (reset! reader-thread/thread (Thread/currentThread))
    (input/add-command rdr "eval-form-at-cursor" #(eval-form-at-cursor rdr) {:key (:eval-form-at-cursor config)})
    (input/add-command rdr "doc-at-cursor" #(doc-at-cursor rdr) {:key (:doc-at-cursor config)})
    (input/add-command rdr "inspect" inspector/inspect {:key (:inspect config)})
    (input/add-command rdr "command-browser" #(command-browser/browse rdr) {:key (:command-browser config)})
    (input/add-command rdr "config-editor" #(edit-config rdr) {:key (:config-editor config)})
    (input/add-command rdr "reload-config" #(reload-config rdr) {:key (:reload-config config)})
    (paredit/install config rdr)
    (try
      (host/apply-keybindings config rdr)
      (catch Exception e
        (println "clojure-cli.repl: :keybindings failed:" (cause-message e))))
    ;; ctrl-c during an eval outside of .readLine needs to interrupt the server
    (.handle (.getTerminal rdr) Terminal$Signal/INT
             (reify Terminal$SignalHandler
               (handle [_ _sig]
                 (nrepl/interrupt session))))
    (println "connected to nREPL on" port)
    (when-let [client-port (:client-port config)]
      (start-client-server client-port))
    (watch-evals port session-id rdr)
    (auto-require @session/current-ns)
    (loop [partial-line nil]
      (when-let [{:keys [line view] :as input} (read-prompt rdr partial-line)]
        (let [code? (not (str/blank? line))]
          (when view (call-in-raw-mode rdr view))
          (when code? (eval-line session line))
          (recur (:partial-line input)))))
    ;; jline and the nrepl client leave non-daemon threads behind
    (.close (.getTerminal rdr))
    (System/exit 0)))
