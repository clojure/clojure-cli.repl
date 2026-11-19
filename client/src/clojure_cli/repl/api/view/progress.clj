(ns clojure-cli.repl.api.view.progress)

(set! *warn-on-reflection* true)

(def default-style
  {:done {}
   :remaining {:faint true}
   :text {}})

(defn render [_widget-state options fraction {:keys [cols]}]
  (let [style (merge default-style (:style options))
        [done-character remaining-character] (:characters options ["█" "░"])
        fraction-in-range (double (max 0 (min 1 (or fraction 0))))
        percent-text (format " %3d%%" (Math/round (* 100 fraction-in-range)))
        bar-cols (max 0 (- cols (count percent-text)))
        done-cols (Math/round (* bar-cols fraction-in-range))
        remaining-cols (- bar-cols done-cols)]
    [[{:text (apply str (repeat done-cols done-character)) :style (:done style)}
      {:text (apply str (repeat remaining-cols remaining-character)) :style (:remaining style)}
      {:text percent-text :style (:text style)}]]))

(def widget
  {:render render})
