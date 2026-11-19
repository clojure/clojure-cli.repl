(ns clojure-cli.repl.api.view.filter-list
  (:require
    [clojure.string :as str]
    [clojure-cli.repl.api.view.field :as field]
    [clojure-cli.repl.api.view.list :as list]))

(set! *warn-on-reflection* true)

(defn ^:private item-text [{:keys [text]} item]
  (str (if text (text item) item)))

(defn ^:private matching-items [widget-state options items]
  (let [filter-text (field/text widget-state)]
    (filter #(str/includes? (item-text options %) filter-text) items)))

(defn ^:private list-size [size]
  (let [filter-rows 2]
    (update size :rows - filter-rows)))

(defn bindings [widget-state options items size]
  (into [[:up ["<up>"] "select"]
         [:down ["<down>"] "select"]
         [:choose ["RET"] "choose"]]
        (field/bindings widget-state options items size)))

(defn step [widget-state options items size [tag :as event]]
  (let [list-step (fn [state list-event]
                    (list/step state options (matching-items state options items) (list-size size) list-event))
        list-event? (contains? #{:up :down} tag)
        after-field-step (field/step widget-state options items size event)
        text-changed? (not= (field/text widget-state) (field/text after-field-step))]
    (cond
      list-event? (list-step widget-state event)
      text-changed? (list-step after-field-step [:top])
      :else after-field-step)))

(defn render [widget-state options items {:keys [cols] :as size}]
  (let [filter-row (first (field/render widget-state options items size))
        line-row [{:text (apply str (repeat cols "─")) :style {:faint true}}]
        list-rows (list/render widget-state options (matching-items widget-state options items) (list-size size))]
    (into [filter-row line-row] list-rows)))

(defn reports [_before after options items _size [tag]]
  (let [chosen-item (list/selected-item after (matching-items after options items))]
    (when (and (= tag :choose) (some? chosen-item))
      {:choose-tag chosen-item})))

(def widget
  {:bindings bindings
   :step step
   :render render
   :reports reports
   :takes-text true})
