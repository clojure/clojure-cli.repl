(ns clojure-cli.repl.api.view.canvas)

(set! *warn-on-reflection* true)

(defn ^:private half-block [color-at [col row]]
  (let [top-color (get color-at [col (* 2 row)])
        bottom-color (get color-at [col (inc (* 2 row))])]
    (cond
      (and top-color bottom-color) {:text "▀" :style {:fg top-color :bg bottom-color}}
      top-color {:text "▀" :style {:fg top-color}}
      :else {:text "▄" :style {:fg bottom-color}})))

(defn pixels
  "Returns the cells of a canvas that shows color-at, a map of [col row] to a color.
   A pixel is the top or bottom half of a cell, so one cell row has two pixel rows."
  [color-at]
  (let [cell-of (fn [[col pixel-row]] [col (Math/floorDiv (long pixel-row) 2)])
        cells (distinct (map cell-of (keys color-at)))]
    (zipmap cells (map #(half-block color-at %) cells))))

(defn render [_widget-state _options cells {:keys [rows cols]}]
  (let [blank {:text " "}
        join (fn [segments] {:text (apply str (map :text segments)) :style (:style (first segments))})
        row-segments (fn [row]
                       (let [segments (map #(get cells [% row] blank) (range cols))]
                         (mapv join (partition-by :style segments))))]
    (mapv row-segments (range rows))))

(def widget
  {:render render})
