(ns clojure-cli.repl.api.view.checkbox)

(set! *warn-on-reflection* true)

(defn bindings [_checked? _options _content _size]
  [[:toggle ["SPC"] "toggle"]])

(defn step [checked? _options _content _size [tag]]
  (case tag
    :toggle (not checked?)
    checked?))

(def default-style
  {:prompt {}
   :text {}
   :focused {:inverse true}})

(defn render [checked? {:keys [prompt focused] :as options} content _size]
  (let [style (merge default-style (:style options))
        mark (if checked? "x" " ")
        mark-style (if focused (:focused style) (:text style))]
    [[{:text (str prompt) :style (:prompt style)}
      {:text "[" :style (:text style)}
      {:text mark :style mark-style}
      {:text (str "] " content) :style (:text style)}]]))

(defn reports [before after _options _content _size _event]
  (when (not= before after)
    {:change-tag after}))

(def widget
  {:bindings bindings
   :step step
   :render render
   :reports reports})
