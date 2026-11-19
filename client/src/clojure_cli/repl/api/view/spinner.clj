(ns clojure-cli.repl.api.view.spinner)

(set! *warn-on-reflection* true)

(def dots ["⠋" "⠙" "⠹" "⠸" "⠼" "⠴" "⠦" "⠧" "⠇" "⠏"])

(def line ["|" "/" "-" "\\"])

(def default-style
  {:frame {}
   :text {}})

(defn render [_widget-state options text _size]
  (let [style (merge default-style (:style options))
        frames (:frames options dots)
        frame-ms 100
        frame-index (mod (quot (or (:time options) 0) frame-ms) (count frames))]
    [[{:text (nth frames frame-index) :style (:frame style)}
      {:text (str " " text) :style (:text style)}]]))

(def widget
  {:render render})
