(ns clojure-cli.repl.command-browser
  (:require
    [clojure-cli.repl.api.input :as input]
    [clojure-cli.repl.api.view :as view])
  (:import
    [org.jline.reader LineReader]))

(set! *warn-on-reflection* true)

(def bindings
  [[:quit ["ESC"] "quit"]])

(defn render [commands _state _size]
  (let [widest-name-cols (apply max (map count (keys commands)))
        command-row (fn [command-name]
                      [{:text (format (str "%-" widest-name-cols "s  ") command-name)}
                       {:text (str (:key (commands command-name))) :style {:faint true}}])]
    [:vertical {}
     [:filter-list {:border {:title "Commands"} :state-path [:names] :prompt "/ " :row command-row :choose-tag :run} (keys commands)]
     [:help {:length 1}]]))

(defn cancelled? [commands command-name]
  (when (:confirm (commands command-name))
    (let [pressed-label (view/dialog (str "Run " command-name "?") {:buttons ["Cancel" "Run"]})]
      (not= "Run" pressed-label))))

(defn step [commands state [tag command-name]]
  (case tag
    :run (if (cancelled? commands command-name) state (view/close command-name))
    :quit (view/close nil)
    state))

(defn added-commands [^LineReader rdr]
  (let [added? (fn [[_ widget]] (contains? (meta widget) ::input/command))
        added-widgets (filter added? (.getWidgets rdr))]
    (into (sorted-map)
          (for [[command-name widget] added-widgets]
            [command-name (::input/command (meta widget))]))))

(defn browse [^LineReader rdr]
  (let [commands (dissoc (added-commands rdr) "command-browser")
        command-name (view/run {:bindings bindings
                                :render (fn [state size] (render commands state size))
                                :step (fn [state event] (step commands state event))})]
    (when command-name
      (.callWidget rdr command-name))))
