(ns clojure-cli.repl.api.view.select
  (:require
    [clojure-cli.repl.api.view.layout :as layout]
    [clojure-cli.repl.api.view.list :as list]))

(set! *warn-on-reflection* true)

(defn bindings [widget-state {:keys [dropdown-node?] :as options} items size]
  (if dropdown-node?
    (into [[:choose ["RET"] "choose"]
           [:cancel ["ESC"] "cancel"]]
          (list/bindings widget-state options items size))
    [[:open ["RET" "SPC"] "open"]]))

(defn ^:private value-row [{:keys [value]} items]
  (max 0 (.indexOf ^java.util.List (vec items) value)))

(defn step [widget-state options items size [tag :as event]]
  (case tag
    :open (assoc widget-state :open? true :selected (value-row widget-state items))
    :choose (assoc widget-state :open? false :value (list/selected-item widget-state items))
    :cancel (assoc widget-state :open? false)
    (list/step widget-state options items size event)))

(def default-style
  (merge list/default-style
         {:prompt {}
          :text {}
          :placeholder {:faint true}
          :focused {:inverse true}}))

(defn ^:private item-text [{:keys [text]} item]
  (str (if text (text item) item)))

(defn ^:private render-row [{:keys [value]} {:keys [prompt focused] :as options}]
  (let [style (merge default-style (:style options))
        chosen? (some? value)
        placeholder (:placeholder options "--select--")
        value-text (if chosen? (item-text options value) placeholder)
        unfocused-style (if chosen? (:text style) (:placeholder style))
        value-style (if focused (:focused style) unfocused-style)]
    [[{:text (str prompt) :style (:prompt style)}
      {:text (str value-text " ▾") :style value-style}]]))

(defn render [widget-state {:keys [dropdown-node?] :as options} items size]
  (if dropdown-node?
    (list/render widget-state options items size)
    (render-row widget-state options)))

(defn overlay [{:keys [open?]} {:keys [prompt] :as options} items _size]
  (when open?
    (let [max-item-rows 10
          inside-rows (min max-item-rows (count items))
          scrollbar-cols (if (> (count items) max-item-rows) 1 0)
          item-widths (map #(layout/text-width (item-text options %)) items)
          inside-cols (+ (reduce max 0 item-widths) scrollbar-cols)]
      [{:rows {:length (+ 2 inside-rows)}
        :cols {:length (+ 2 inside-cols)}
        :indent (layout/text-width (str prompt))}
       [:select (assoc options :border {} :dropdown-node? true) items]])))

(defn state [value]
  {:value value})

(defn value [widget-state]
  (:value widget-state))

(defn reports [before after _options _content _size _event]
  (let [value-before (value before)
        value-after (value after)]
    (when (not= value-before value-after)
      {:change-tag value-after})))

(def widget
  {:bindings bindings
   :step step
   :render render
   :overlay overlay
   :reports reports})
