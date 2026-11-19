(ns clojure-cli.repl.api.view.list
  (:require
    [clojure-cli.repl.api.view.layout :as layout]
    [clojure-cli.repl.api.view.viewport :as viewport]))

(set! *warn-on-reflection* true)

(def default-style (merge viewport/default-style {:selected {:inverse true}}))

(defn ^:private item-text [{:keys [text]} item]
  (str (if text (text item) item)))

(defn ^:private row-by-number [{:keys [text row] :as options} items]
  (let [item-row (cond
                   (and text row) (throw (ex-info "clojure-cli.repl: list has both :text and :row" {:options options}))
                   row row
                   :else (fn [item] [{:text (item-text options item)}]))
        item-vec (vec items)]
    (fn [i] (item-row (nth item-vec i)))))

(defn ^:private select-row [widget-state rows-options content size row]
  (let [last-row (dec (count content))
        clamped-row (max 0 (min row last-row))]
    (viewport/show-row (assoc widget-state :selected clamped-row) rows-options content size clamped-row)))

(defn ^:private select-into-range [widget-state rows-options content size]
  (select-row widget-state rows-options content size (:selected widget-state 0)))

(defn ^:private viewport-options [options items]
  (assoc (select-keys options [:scrollbar :style]) :row (row-by-number options items)))

(defn bindings [widget-state options items size]
  (let [rows-options (viewport-options options items)
        content (range (count items))
        select (when (> (count items) 1) "select")
        in-range (select-into-range widget-state rows-options content size)
        sideways (when (viewport/scrolls-sideways? in-range rows-options content size) "sideways")]
    [[:up ["<up>" "k"] select]
     [:down ["<down>" "j"] select]
     [:page-up ["b" "C-u"]]
     [:page-down ["SPC" "C-d"]]
     [:top ["<home>"]]
     [:bottom ["<end>"]]
     [:left ["<"] sideways]
     [:right [">"] sideways]]))

(defn step [widget-state options items {:keys [rows] :as size} [tag :as event]]
  (let [rows-options (viewport-options options items)
        content (range (count items))
        {:keys [selected] :as widget-state} (select-into-range widget-state rows-options content size)
        select (fn [row] (select-row widget-state rows-options content size row))]
    (case tag
      :up (select (dec selected))
      :down (select (inc selected))
      :page-up (select (- selected rows))
      :page-down (select (+ selected rows))
      :top (select 0)
      :bottom (select (count items))
      (:left :right) (viewport/step widget-state rows-options content size event)
      widget-state)))

(defn render [widget-state {:keys [style] :as options} items {:keys [cols] :as size}]
  (let [row-of (row-by-number options items)
        rows-options (assoc (select-keys options [:scrollbar :style]) :row row-of)
        content (range (count items))
        {:keys [selected col-offset] :as widget-state} (select-into-range widget-state rows-options content size)
        style (merge default-style style)
        width (+ cols col-offset)
        highlight (fn [row]
                    (mapv #(update % :style merge (:selected style)) (layout/pad-row (vec row) width)))
        shown-row (fn [i]
                    (if (= i selected)
                      (highlight (row-of i))
                      (row-of i)))]
    (viewport/render widget-state (assoc rows-options :row shown-row) content size)))

(defn selected-item [widget-state items]
  (let [selected (:selected widget-state 0)
        last-index (max 0 (dec (count items)))]
    (nth items (min selected last-index) nil)))

(defn reports [before after {:keys [more]} items {:keys [rows]} _event]
  (let [item-before (selected-item before items)
        item-after (selected-item after items)
        changed? (not= item-before item-after)
        last-item-visible? (>= (+ (:offset after) rows) (count items))
        page-needed? (and more last-item-visible?)]
    (cond-> {}
      changed? (assoc :change-tag item-after)
      page-needed? (assoc :page-tag (count items)))))

(def widget
  {:bindings bindings
   :step step
   :render render
   :reports reports})
