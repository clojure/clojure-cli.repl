(ns clojure-cli.repl.api.view.tabs)

(set! *warn-on-reflection* true)

(defn bindings [_widget-state _options _titles _size]
  [[:left ["<left>" "h"] "select tab"]
   [:right ["<right>" "l"] "select tab"]])

(defn ^:private selected-tab [widget-state titles]
  (mod (or widget-state 0) (count titles)))

(defn step [widget-state _options titles _size [tag]]
  (let [selected (selected-tab widget-state titles)]
    (case tag
      :left (selected-tab (dec selected) titles)
      :right (selected-tab (inc selected) titles)
      selected)))

(def default-style
  {:text {}
   :selected {:inverse true}
   :focused {:inverse true :bold true}})

(defn render [widget-state {:keys [focused] :as options} titles _size]
  (let [style (merge default-style (:style options))
        selected (selected-tab widget-state titles)
        selected-tab-style (if focused (:focused style) (:selected style))
        tabs (map-indexed (fn [i title]
                            {:text (str " " title " ")
                             :style (if (= i selected) selected-tab-style (:text style))})
                          titles)
        divider {:text "│" :style (:text style)}]
    [(vec (interpose divider tabs))]))

(defn selected-title [widget-state titles]
  (nth titles (selected-tab widget-state titles)))

(defn reports [before after _options titles _size _event]
  (let [title-before (selected-title before titles)
        title-after (selected-title after titles)]
    (when (not= title-before title-after)
      {:change-tag title-after})))

(def widget
  {:bindings bindings
   :step step
   :render render
   :reports reports})
