(ns clojure-cli.repl.api.view.viewport
  (:require
    [clojure-cli.repl.api.view.layout :as layout]))

(set! *warn-on-reflection* true)

(def default-style
  {:track {}
   :thumb {:inverse true}})

(defn ^:private screen-rows [{:keys [wrap scrollbar] :or {scrollbar true} :as options} {:keys [cols]} data-row]
  (let [wrap-cols (if scrollbar (dec cols) cols)
        row-of (:row options identity)
        row (row-of data-row)]
    (if wrap
      (layout/wrap-row row wrap-cols)
      [row])))

(defn ^:private visible-rows [options content {:keys [rows] :as size} offset]
  (let [data-rows (take rows (drop offset content))]
    (take rows (mapcat #(screen-rows options size %) data-rows))))

(defn ^:private visible-width [options content size offset]
  (reduce max 0 (map layout/row-width (visible-rows options content size offset))))

(defn ^:private fit-count [{:keys [wrap] :as options} {:keys [rows] :as size} data-rows]
  (let [height (fn [data-row] (if wrap (count (screen-rows options size data-row)) 1))
        heights (map height data-rows)
        fitting (take-while #(<= % rows) (reductions + heights))]
    (max 1 (count fitting))))

(defn ^:private last-offset [options content {:keys [rows] :as size}]
  (let [total (count content)
        last-rows (reverse (drop (- total rows) content))]
    (- total (fit-count options size last-rows))))

(defn ^:private scrollbar-shown? [{:keys [scrollbar] :or {scrollbar true} :as options} content size]
  (and scrollbar (pos? (last-offset options content size))))

(defn ^:private text-cols [options content {:keys [cols] :as size}]
  (if (scrollbar-shown? options content size) (dec cols) cols))

(defn ^:private clamp [value low high]
  (max low (min value high)))

(defn ^:private clamp-col-offset [options content size offset col-offset]
  (if (pos? col-offset)
    (let [widest (visible-width options content size offset)
          visible-cols (text-cols options content size)
          last-col-offset (- widest visible-cols)]
      (clamp col-offset 0 last-col-offset))
    0))

(defn ^:private scroll-to [widget-state options content size offset col-offset]
  (let [clamped-offset (clamp offset 0 (last-offset options content size))]
    (assoc widget-state
           :offset clamped-offset
           :col-offset (clamp-col-offset options content size clamped-offset col-offset))))

(defn ^:private scroll-into-range [{:keys [offset col-offset] :or {offset 0 col-offset 0} :as widget-state} options content size]
  (scroll-to widget-state options content size offset col-offset))

(defn scrolls-sideways?
  "Returns true when a visible row is wider than the text area."
  [widget-state options content size]
  (let [{:keys [offset]} (scroll-into-range widget-state options content size)]
    (> (visible-width options content size offset) (text-cols options content size))))

(defn bindings [widget-state options content size]
  (let [scroll (when (pos? (last-offset options content size)) "scroll")
        sideways (when (scrolls-sideways? widget-state options content size) "sideways")]
    [[:up ["<up>" "k"] scroll]
     [:down ["<down>" "j"] scroll]
     [:page-up ["b" "C-u"]]
     [:page-down ["SPC" "C-d"]]
     [:top ["<home>"]]
     [:bottom ["<end>"]]
     [:left ["<"] sideways]
     [:right [">"] sideways]]))

(defn show-row
  "Returns widget-state scrolled to make row visible."
  [widget-state options content {:keys [rows] :as size} row]
  (let [{:keys [offset col-offset] :as widget-state} (scroll-into-range widget-state options content size)
        bottom-offset (inc (- row rows))]
    (cond
      (< row offset) (scroll-to widget-state options content size row col-offset)
      (>= row (+ offset rows)) (scroll-to widget-state options content size bottom-offset col-offset)
      :else widget-state)))

(defn step [widget-state options content size [tag]]
  (let [{:keys [offset col-offset] :as widget-state} (scroll-into-range widget-state options content size)
        page (fit-count options size (drop offset content))
        rows-above (take offset content)
        col-step (max 1 (quot (text-cols options content size) 2))
        scroll (fn [offset col-offset] (scroll-to widget-state options content size offset col-offset))]
    (case tag
      :up (scroll (dec offset) col-offset)
      :down (scroll (inc offset) col-offset)
      :page-up (scroll (last-offset options rows-above size) col-offset)
      :page-down (scroll (+ offset page) col-offset)
      :top (scroll 0 col-offset)
      :bottom (scroll (count content) col-offset)
      :left (scroll offset (- col-offset col-step))
      :right (scroll offset (+ col-offset col-step))
      widget-state)))

(defn ^:private scrollbar-column [offset total last-page rows style]
  (let [thumb-size (max 1 (quot (* rows last-page) total))
        thumb-start (quot (* offset (- rows thumb-size)) (- total last-page))
        thumb-end (+ thumb-start thumb-size)]
    (mapv (fn [row-num]
            (if (and (<= thumb-start row-num) (< row-num thumb-end))
              {:text " " :style (:thumb style)}
              {:text "│" :style (:track style)}))
          (range rows))))

(defn render [widget-state options content {:keys [rows] :as size}]
  (let [{:keys [offset col-offset]} (scroll-into-range widget-state options content size)
        style (merge default-style (:style options))
        total (count content)
        last-page (- total (last-offset options content size))
        visible (map #(layout/drop-cols % col-offset) (visible-rows options content size offset))
        text-rows (layout/render [:rows {} visible] {:rows rows :cols (text-cols options content size)})]
    (if (scrollbar-shown? options content size)
      (mapv conj text-rows (scrollbar-column offset total last-page rows style))
      text-rows)))

(defn position
  "Returns which rows and columns are visible."
  [widget-state options content size]
  (let [{:keys [offset col-offset]} (scroll-into-range widget-state options content size)
        total (count content)
        widest (visible-width options content size offset)]
    {:from (min (inc offset) total)
     :to (min total (+ offset (fit-count options size (drop offset content))))
     :total total
     :col-from (min (inc col-offset) widest)
     :col-to (min widest (+ col-offset (text-cols options content size)))
     :widest widest}))

(def widget
  {:bindings bindings
   :step step
   :render render})
