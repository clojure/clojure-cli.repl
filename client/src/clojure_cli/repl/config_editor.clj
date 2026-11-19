(ns clojure-cli.repl.config-editor
  (:require
    [clojure.edn :as edn]
    [clojure.java.io :as jio]
    [clojure.main :as main]
    [clojure.string :as str]
    [clojure.tools.deps.config :as dc]
    [clojure.tools.deps.config.edit :as dc-edit]
    [clojure-cli.repl.api.input :as input]
    [clojure-cli.repl.api.output :as output]
    [clojure-cli.repl.api.session :as session]
    [clojure-cli.repl.api.view :as view]
    [clojure-cli.repl.api.view.field :as field]
    [clojure-cli.repl.api.view.select :as select]
    [clojure-cli.repl.api.view.tabs :as tabs]
    [clojure-cli.repl.api.view.text-area :as text-area]
    [clojure-cli.repl.config :as config]
    [clojure-cli.repl.host :as host]
    [clojure-cli.repl.nrepl :as nrepl]
    [rewrite-clj.node :as node]
    [rewrite-clj.parser :as parser]
    [rewrite-clj.zip :as zip]))

(set! *warn-on-reflection* true)

(def lib 'org.clojure/clojure-cli.repl)

(def var-options
  [{:config-key :print-length :type :int}
   {:config-key :print-level :type :int}
   {:config-key :print-meta :type :boolean}
   {:config-key :print-namespace-maps :type :boolean}
   {:config-key :warn-on-reflection :type :boolean}
   {:config-key :unchecked-math :type :choice :choices [false true :warn-on-boxed]}
   {:config-key :assert :type :boolean}
   {:config-key :compile-path :type :string}])

(def auto-require-example
  ";; Libspecs required into each namespace. Example:
;; [[clojure.string :as str]]
")

(def repl-options
  [{:config-key :follow-editor-ns :type :boolean}
   {:config-key :echo-editor-code :type :boolean}
   {:config-key :auto-require :type :file-text :example auto-require-example}])

(def key-options
  (for [config-key config/command-keys]
    {:config-key config-key :type :key-string}))

(def input-options
  [{:config-key :editing-mode :type :choice :choices [:emacs :vi]}
   {:config-key :bracket-pairs :type :boolean}
   {:config-key :history :type :choice :choices [:user :project]}])

(def options
  (reduce into [] [var-options repl-options input-options key-options]))

(def hook-keys
  [:eval-hook :print-hook :caught-hook])

(def tab-titles
  ["Vars" "REPL" "Input" "Keys" "Hooks"])

(def bindings
  [[:quit ["ESC"] "quit"]])

(defn request-dynamic-vars [values]
  (let [message {:op "dynamic-vars" :values (pr-str values)}]
    (edn/read-string (:values (nrepl/request @session/session message)))))

(defn file-value [location config-key]
  (let [file-text (slurp (dc/config-file location lib))
        zloc (zip/get (zip/of-string file-text {:track-position? true}) config-key)
        [_ column] (zip/position zloc)]
    {:text (zip/string zloc) :indent (dec column)}))

(defn remove-indent [text n]
  (let [[first-line & more-lines] (str/split text #"\n" -1)
        remove-spaces (fn [line]
                        (let [spaces (count (re-find #"^ *" line))]
                          (subs line (min n spaces))))]
    (str/join "\n" (cons first-line (map remove-spaces more-lines)))))

(defn add-indent [text n]
  (str/replace text "\n" (str "\n" (str/join (repeat n " ")))))

(defn config-location [config-key]
  (let [sets-key? (fn [location] (contains? (dc/read-config location lib) config-key))]
    (first (filter sets-key? [:project :user]))))

(defn value-node [config-key]
  (let [location (config-location config-key)]
    (when location
      (let [{:keys [text indent]} (file-value location config-key)]
        (parser/parse-string (remove-indent text indent))))))

(defn widget-state [values {:keys [config-key type example]}]
  (let [value (get values config-key)]
    (case type
      :boolean value
      :choice (select/state value)
      :file-text (text-area/state (str (or value example)))
      (field/state (str value)))))

(defn init-state [values]
  (into {}
        (for [option options]
          [(:config-key option) (widget-state values option)])))

(def label-cols
  (let [gap 2
        config-key-cols (map #(count (str (:config-key %))) options)]
    (+ gap (apply max config-key-cols))))

(defn option-label [config-key]
  (format (str "%-" label-cols "s") config-key))

(defn new-code [config-key]
  (case config-key
    :prompt {:code 'dev.prompt/prompt :path "src/dev/prompt.clj" :template "dev/prompt.clj"}
    :keybindings {:code 'dev.keybindings/install :path "src/dev/keybindings.clj" :template "dev/keybindings.clj"}
    :middleware {:code 'dev.middleware/middleware :path "src/dev/middleware.clj" :template "dev/middleware.clj"}
    {:code (symbol "dev.hooks" (name config-key)) :path "src/dev/hooks.clj" :template "dev/hooks.clj"}))

(defn code-input [state config-key]
  (let [code (get state config-key)
        button-options {:length 1 :state-path [:code-button config-key] :prompt (option-label config-key)}]
    (if code
      [:button (assoc button-options :press-tag [:edit config-key code]) (str code)]
      [:button (assoc button-options :press-tag [:create config-key]) (str "Create " (:code (new-code config-key)))])))

(defn middleware-inputs [state]
  (let [entry-input (fn [i middleware]
                      (let [label (if (zero? i) :middleware "")]
                        [:button {:length 1
                                  :state-path [:code-button :middleware i]
                                  :prompt (option-label label)
                                  :press-tag [:edit :middleware middleware]}
                         (str middleware)]))]
    (if (:middleware state)
      (map-indexed entry-input (:middleware state))
      [(code-input state :middleware)])))

(defn option-input [{:keys [config-key type choices]}]
  (let [label (option-label config-key)]
    (case type
      :boolean [:checkbox {:length 1 :state-path [config-key] :prompt label} ""]
      :choice [:select {:length 1 :state-path [config-key] :prompt label} choices]
      :int [:field {:length 1 :state-path [config-key] :prompt label :pattern #"\d*"}]
      :file-text [:text-area {:length 8 :state-path [config-key] :border {:title (str config-key)}}]
      [:field {:length 1 :state-path [config-key] :prompt label}])))

(def key-hint "Type each key as text.  C-x r is 5 literal characters")

(defn render [state _size]
  (let [tab-title (tabs/selected-title (:tab state) tab-titles)
        tab-inputs (case tab-title
                     "Vars" (map option-input var-options)
                     "REPL" (cons (code-input state :prompt) (map option-input repl-options))
                     "Input" (map option-input input-options)
                     "Keys" (cons (code-input state :keybindings) (map option-input key-options))
                     "Hooks" (into (mapv (fn [config-key] (code-input state config-key)) hook-keys)
                                   (middleware-inputs state)))
        hint (when (= "Keys" tab-title) key-hint)]
    [:vertical {}
     [:tabs {:length 1 :state-path [:tab]} tab-titles]
     (into [:vertical {:border {} :scroll true}] tab-inputs)
     [:rows {:length 1} [[{:text (or (:message state) hint "")}]]]
     [:help {:length 1}]]))

(defn first-form [text]
  (let [nodes (node/children (parser/parse-string-all text))]
    (first (remove node/whitespace-or-comment? nodes))))

(defn option-value [state {:keys [config-key type]}]
  (let [option-state (get state config-key)]
    (case type
      :boolean option-state
      :choice (select/value option-state)
      :int (parse-long (field/text option-state))
      :file-text (first-form (text-area/text option-state))
      (not-empty (field/text option-state)))))

(defn form-values [state]
  (for [option options]
    [(:config-key option) (option-value state option)]))

(defn check-value [state option]
  (let [value (option-value state option)]
    (case (:type option)
      :file-text (when value (node/sexpr value))
      :key-string (when value (input/key-sequence value))
      nil)))

(defn form-error [state]
  (try
    (doseq [option options]
      (check-value state option))
    (catch Exception e
      (ex-message e))))

(defn changed-values [values state]
  (let [changed? (fn [[config-key value]] (not= value (get values config-key)))]
    (filter changed? (form-values state))))

(defn save-text [location config-key node]
  (dc-edit/assoc-config location lib config-key (node/sexpr node))
  (let [{:keys [indent]} (file-value location config-key)
        text (add-indent (str node) indent)]
    (dc-edit/assoc-config location lib config-key (parser/parse-string text))))

(defn save [location changed]
  (doseq [[config-key form-value] changed]
    (if (node/node? form-value)
      (save-text location config-key form-value)
      (dc-edit/assoc-config location lib config-key form-value))))

(defn save-and-close [state location changed]
  (try
    (save location changed)
    (view/close :saved)
    (catch Exception e
      (assoc state :message (str "Not saved: " (ex-message e))))))

(defn save-or-discard [state changed]
  (let [dialog-text (str/join "\n" (cons "Save the changes to these keys?" (map first changed)))
        answer (view/dialog dialog-text {:buttons ["Save to project" "Save to user" "Discard"]})
        location (case answer
                   "Save to project" :project
                   "Save to user" :user
                   nil)
        discard? (= answer "Discard")]
    (cond
      discard? (view/close nil)
      location (save-and-close state location changed)
      :else state)))

(defn keep-editing-or-discard [state error]
  (let [answer (view/dialog error {:buttons ["Keep editing" "Discard"]})]
    (if (= answer "Discard")
      (view/close nil)
      state)))

(defn quit [values state]
  (if-let [error (form-error state)]
    (keep-editing-or-discard state error)
    (let [changed (changed-values values state)]
      (if (empty? changed)
        (view/close nil)
        (save-or-discard state changed)))))

(defn source-file [ns-name]
  (let [path (str/replace (namespace-munge ns-name) "." "/")
        resource (jio/resource (str path ".clj"))
        on-disk? (and resource (= "file" (.getProtocol resource)))]
    (when on-disk?
      (jio/file resource))))

(defn template-source [template]
  (slurp (jio/resource (str "clojure_cli/repl/templates/" template))))

(defn definition [source code-name]
  (let [forms (take-while some? (iterate zip/right (zip/of-string source)))
        defines? (fn [form] (= code-name (some-> form zip/down zip/right zip/string)))]
    (first (filter defines? forms))))

(defn write-source-files [location config-key]
  (let [{:keys [code path template]} (new-code config-key)
        file (dc/data-file location lib path)
        deps-file (dc/data-file location lib "deps.edn")
        source (template-source template)
        code-name (name code)
        hook? (some #(= config-key %) hook-keys)
        missing-file? (not (.exists file))
        missing-hook? (and (not missing-file?) hook? (not (definition (slurp file) code-name)))]
    (cond
      missing-file? (do (jio/make-parents file)
                        (spit file source))
      missing-hook? (spit file (str "\n" (zip/string (definition source code-name)) "\n") :append true))
    (when-not (.exists deps-file)
      (spit deps-file "{:paths [\"src\"]}\n"))))

(defn paths-message [location]
  (let [deps-file (dc/data-file location lib "deps.edn")
        paths (:paths (edn/read-string (slurp deps-file)))
        src-path? (some #(= "src" %) paths)]
    (when-not src-path?
      (str "To keep the change after a restart, add \"src\" to :paths in " deps-file))))

(defn one-line [text]
  (str/replace (str/trim text) "\n" " "))

(defn client-load-error [state file]
  (try
    (load-file (str file))
    (host/apply-keybindings state @output/reader)
    nil
    (catch Exception e
      (one-line (main/err->msg e)))))

(defn server-load-error [state config-key file]
  (try
    (nrepl/load-source @session/session file)
    (if (= :middleware config-key)
      (nrepl/install-middleware @session/session)
      (nrepl/install-hooks @session/session state))
    nil
    (catch Exception e
      (one-line (ex-message e)))))

(defn load-error [state config-key file]
  (if (some #(= config-key %) [:eval-hook :print-hook :caught-hook :middleware])
    (server-load-error state config-key file)
    (client-load-error state file)))

(defn edit-and-load [state config-key file]
  (if (view/edit-file (str file))
    (or (load-error state config-key file) "Loaded")
    "Not loaded. The editor did not start or exited with an error."))

(defn edit-code [state config-key code]
  (let [code-ns (symbol (namespace code))
        file (source-file code-ns)
        message (if file
                  (edit-and-load state config-key file)
                  (str "No source file on disk for " code-ns))]
    (assoc state :message message)))

(defn save-code [location config-key value]
  (dc-edit/assoc-config location lib config-key value)
  (swap! config/config assoc config-key value))

(defn remove-code [state config-key code]
  (let [location (config-location config-key)
        value (when (= :middleware config-key)
                (filterv (fn [middleware] (not= code middleware))
                         (:middleware (dc/read-config location lib))))
        message (str "Removed " code " from the config. The source file is not changed.")
        removed (assoc state config-key (not-empty value) :message message)]
    (try
      (nrepl/install-hooks @session/session removed)
      (save-code location config-key value)
      (host/apply-keybindings @config/config @output/reader)
      (when (= :middleware config-key)
        (nrepl/install-middleware @session/session))
      removed
      (catch Exception e
        (assoc state :message (str "Not removed: " (ex-message e)))))))

(defn edit-or-remove [state config-key code]
  (let [answer (view/dialog (str code) {:buttons ["Edit" "Remove"]})]
    (case answer
      "Edit" (edit-code state config-key code)
      "Remove" (remove-code state config-key code)
      state)))

(defn load-and-save-error [state location config-key file]
  (let [value (get state config-key)]
    (if (= :middleware config-key)
      (do (save-code location config-key value)
          (when-let [error (load-error state config-key file)]
            (save-code location config-key [])
            error))
      (or (load-error state config-key file)
          (do (save-code location config-key value)
              nil)))))

(defn create-prompt-middleware [state location]
  (let [{:keys [code path]} (new-code :middleware)
        entries (:middleware state)]
    (cond
      (some #(= code %) entries) state
      entries (assoc state :message (str "Loaded. :middleware is not empty: " code " not added"))
      :else (let [middleware-location (or (config-location :middleware) location)
                  file (dc/data-file middleware-location lib path)
                  created (assoc state :middleware [code])]
              (write-source-files middleware-location :middleware)
              (if-let [error (load-and-save-error created middleware-location :middleware file)]
                (assoc state :message (str "Loaded. " code " not added: " error))
                (assoc created :message (str "Loaded. Also created " code)))))))

(defn create-and-edit [state config-key location]
  (try
    (write-source-files location config-key)
    (host/add-to-classpath [(dc/data-file location lib "src")])
    (let [{:keys [code path]} (new-code config-key)
          file (dc/data-file location lib path)
          value (if (= :middleware config-key) [code] code)
          created (assoc state config-key value :message "Loaded")
          error (cond
                  (not (view/edit-file (str file))) "The editor did not start or exited with an error."
                  (not (definition (slurp file) (name code))) (str code " not found in " file)
                  :else (load-and-save-error created location config-key file))]
      (if error
        (assoc state :message (str "Not created: " error))
        (let [with-middleware (if (= :prompt config-key)
                                (create-prompt-middleware created location)
                                created)
              message (paths-message location)]
          (if message
            (assoc with-middleware :message message)
            with-middleware))))
    (catch Exception e
      (assoc state :message (str "Not created: " (ex-message e))))))

(defn ask-location [config-key]
  (let [answer (view/dialog (str "Create " config-key " in which config?") {:buttons ["Project" "User"]})]
    (case answer
      "Project" :project
      "User" :user
      nil)))

(defn create-code [state config-key]
  (let [path (:path (new-code config-key))
        has-file? (fn [location] (.exists (dc/data-file location lib path)))
        file-location (first (filter has-file? [:project :user]))
        middleware-location (when (= :middleware config-key)
                              (config-location :middleware))
        location (or middleware-location file-location (ask-location config-key))]
    (if location
      (create-and-edit state config-key location)
      state)))

(defn press [state [action config-key code]]
  (case action
    :edit (edit-or-remove state config-key code)
    :create (create-code state config-key)))

(defn step [values state [tag]]
  (cond
    (= :quit tag) (quit values state)
    (vector? tag) (press state tag)
    :else state))

(defn show []
  (let [values (merge @config/config
                      (request-dynamic-vars {})
                      {:auto-require (value-node :auto-require)})
        code-values (assoc (select-keys values [:prompt :keybindings :eval-hook :print-hook :caught-hook])
                           :middleware (not-empty (:middleware values)))]
    (view/run {:init (merge (init-state values) code-values)
               :bindings bindings
               :render render
               :step (fn [state event] (step values state event))})))
