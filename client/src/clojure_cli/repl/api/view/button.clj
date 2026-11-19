(ns clojure-cli.repl.api.view.button)

(set! *warn-on-reflection* true)

(defn bindings [_widget-state _options _content _size]
  [[:press ["RET" "SPC"] "press button"]])

(def default-style
  {:prompt {}
   :text {}
   :focused {:inverse true}})

(defn render [_widget-state {:keys [prompt focused border] :as options} content _size]
  (let [style (merge default-style (:style options))
        text-style (if focused (:focused style) (:text style))
        text (if border
               (str " " content " ")
               (str "[ " content " ]"))]
    [[{:text (str prompt) :style (:prompt style)}
      {:text text :style text-style}]]))

(defn reports [_before _after _options _content _size [tag]]
  (case tag
    :press {:press-tag nil}
    nil))

(def widget
  {:bindings bindings
   :render render
   :reports reports})
