(ns clojure-cli.repl.api.input
  (:require
    [clojure.string :as str]
    [clojure-cli.repl.api.output :as output])
  (:import
    [org.jline.keymap KeyMap]
    [org.jline.reader LineReader Reference Widget]
    [org.jline.utils InfoCmp$Capability]))

(set! *warn-on-reflection* true)

(defn widget
  "Reify a zero-arg fn as a JLine widget to use with `bind-key`.
  Any return value from the function is ignored. An exception is printed above the prompt."
  [f]
  (reify Widget
    (apply [_]
      (try
        (f)
        (catch Exception e
          (output/print-above [{:text (str "clojure-cli.repl: command failed: " (ex-message e))}])))
      true)))

(def ^:private named-keys
  {"TAB" "\t" "RET" "\r" "SPC" " " "ESC" "\u001b" "DEL" "\u007f"})

(def ^:private special-keys
  {"<up>"    InfoCmp$Capability/key_up
   "<down>"  InfoCmp$Capability/key_down
   "<left>"  InfoCmp$Capability/key_left
   "<right>" InfoCmp$Capability/key_right
   "<home>"  InfoCmp$Capability/key_home
   "<end>"   InfoCmp$Capability/key_end
   "<backtab>" InfoCmp$Capability/key_btab})

(def ^:private ctrl-form-chars
  (set "@ABCDEFGHIJKLMNOPQRSTUVWXYZ[\\]^_?abcdefghijklmnopqrstuvwxyz "))

(defn ^:private invalid-key-string [key-string reason]
  (throw (ex-info (str "invalid key string " (pr-str key-string) ": " reason)
                  {:key-string key-string})))

(defn ^:private unmodified-chars [key-string modifiers base-key]
  (let [modified? (seq modifiers)
        special-key? (re-matches #"<.+>" base-key)
        special-chars (when-let [capability (special-keys base-key)]
                        (when-not modified? (KeyMap/key (output/terminal) capability)))
        single-char? (= 1 (count base-key))]
    (cond
      (empty? base-key) (invalid-key-string key-string (str modifiers " has no key"))
      special-chars special-chars
      (and special-key? modified?) (invalid-key-string key-string (str "C- and M- cannot be used with " base-key))
      special-key? (invalid-key-string key-string (str "unknown special key " base-key))
      (named-keys base-key) (named-keys base-key)
      (or (not modified?) single-char?) base-key
      :else (invalid-key-string key-string (str modifiers base-key " modifies more than one key")))))

(defn ^:private keystroke-chars [key-string keystroke]
  (let [[_ modifiers base-key] (re-matches #"((?:[CM]-)*)(.*)" keystroke)
        ctrl? (str/includes? modifiers "C-")
        meta? (str/includes? modifiers "M-")
        base-chars (unmodified-chars key-string modifiers base-key)
        ctrl-form? (ctrl-form-chars (first base-chars))
        ctrl-chars (if ctrl? (KeyMap/ctrl (first base-chars)) base-chars)
        modified-chars (if meta? (KeyMap/alt ^String ctrl-chars) ctrl-chars)]
    (cond
      (and ctrl? (not ctrl-form?)) (invalid-key-string key-string (str "C- cannot be used with " base-key))
      (str/includes? modified-chars (KeyMap/ctrl \c)) (invalid-key-string key-string "C-c interrupts and cannot be bound")
      :else modified-chars)))

(defn key-sequence
  "Return the characters the terminal sends when `key-string` is typed.
  `key-string` uses Emacs key notation: `C-e`, `C-M-f`, `C-x d`, `TAB`, `<up>`."
  [key-string]
  (apply str (map #(keystroke-chars key-string %) (str/split (str/trim key-string) #"\s+"))))

(def ^:private bound-keys (atom []))

(defn bind-key
  "Run `widget` when `keyseq` is typed. `keyseq` is the raw characters the
  terminal sends for a key. A plain string for simple keys,
  or the KeyMap helpers ctrl/alt/key for special keys.
  Example: `(KeyMap/ctrl \\E)` for Ctrl-E."
  ([reader keyseq widget] (bind-key reader keyseq widget LineReader/MAIN))
  ([^LineReader reader ^CharSequence keyseq widget keymap]
   (let [^KeyMap jline-keymap (.get (.getKeyMaps reader) keymap)]
     (swap! bound-keys conj [jline-keymap keyseq])
     (.bind jline-keymap widget keyseq))))

(defn unbind-keys
  "Unbind each key that `bind-key` bound."
  []
  (doseq [[^KeyMap jline-keymap ^CharSequence keyseq] @bound-keys]
    (.unbind jline-keymap keyseq))
  (reset! bound-keys []))

(defn set-command-key [^LineReader reader command-name key-string]
  (let [widgets (.getWidgets reader)
        command (.get widgets command-name)
        current-key-string (:key (::command (meta command)))
        current-keyseq (some-> current-key-string key-sequence)
        new-keyseq (some-> key-string key-sequence)]
    (.put widgets command-name (vary-meta command assoc-in [::command :key] key-string))
    (doseq [keymap-name [LineReader/MAIN LineReader/VICMD]]
      (let [^KeyMap keymap (.get (.getKeyMaps reader) keymap-name)]
        (when current-keyseq
          (.unbind keymap ^CharSequence current-keyseq))
        (when new-keyseq
          (.bind keymap (Reference. command-name) ^CharSequence new-keyseq))))))

(defn add-command
  "Add the zero-arg function `f` as a command named `command-name`."
  ([reader command-name f] (add-command reader command-name f nil))
  ([^LineReader reader command-name f options]
   (.put (.getWidgets reader) command-name (with-meta (widget f) {::command (dissoc options :key)}))
   (set-command-key reader command-name (:key options))))
