(ns clojure-cli.repl.api.view.table
  (:require
    [clojure.string :as str]
    [clojure-cli.repl.api.view.layout :as layout]
    [clojure-cli.repl.api.view.list :as list]))

(set! *warn-on-reflection* true)

(def default-style (merge list/default-style {:header {:bold true}}))

(def ^:private divider " │ ")

(defn ^:private row-cols [{:keys [scrollbar] :or {scrollbar true}} {:keys [cols]}]
  (max 0 (if scrollbar (dec cols) cols)))

(defn ^:private column-widths [{:keys [columns] :as options} size]
  (let [divider-cols (* (count divider) (dec (count columns)))
        column-cols (max 0 (- (row-cols options size) divider-cols))]
    (layout/divide column-cols columns)))

(defn ^:private cell [value width]
  (let [row [{:text (str/replace (str value) "\n" " ")}]
        cut-row (if (> (layout/row-width row) width)
                  (conj (layout/clip-row row (max 0 (dec width))) {:text "…"})
                  row)]
    (layout/pad-row (layout/clip-row cut-row width) width)))

(defn ^:private table-row [values widths]
  (let [cells (map cell values widths)]
    (reduce into [] (interpose [{:text divider}] cells))))

(defn ^:private list-options [{:keys [columns] :as options} size]
  (let [widths (column-widths options size)
        item-row (fn [item]
                   (let [values (map (fn [column] ((:text column) item)) columns)]
                     (table-row values widths)))]
    (assoc (select-keys options [:scrollbar :style]) :row item-row)))

(defn ^:private list-size [{:keys [rows cols]}]
  {:rows (max 0 (dec rows)) :cols cols})

(defn bindings [widget-state options items size]
  (list/bindings widget-state (list-options options size) items (list-size size)))

(defn step [widget-state options items size event]
  (list/step widget-state (list-options options size) items (list-size size) event))

(defn render [widget-state {:keys [columns] :as options} items size]
  (let [style (merge default-style (:style options))
        titles (map :title columns)
        title-row (table-row titles (column-widths options size))
        header-row (mapv #(assoc % :style (:header style)) title-row)
        list-rows (list/render widget-state (list-options options size) items (list-size size))]
    (into [header-row] list-rows)))

(defn selected-item [widget-state items]
  (list/selected-item widget-state items))

(defn reports [before after options items size event]
  (list/reports before after options items (list-size size) event))

(def widget
  {:bindings bindings
   :step step
   :render render
   :reports reports})
