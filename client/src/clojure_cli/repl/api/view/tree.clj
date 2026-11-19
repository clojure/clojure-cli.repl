(ns clojure-cli.repl.api.view.tree
  (:require
    [clojure-cli.repl.api.view.list :as list]))

(set! *warn-on-reflection* true)

(def default-style list/default-style)

(defn ^:private can-open? [{:keys [children] :as options} item]
  (let [branch? (:branch? options #(seq (children %)))]
    (branch? item)))

(defn ^:private item-entries [{:keys [children] :as options} open path item]
  (let [open? (and (contains? open path) (can-open? options item))
        entry {:item item :path path :open? open?}
        child-entries (fn [i child] (item-entries options open (conj path i) child))]
    (if open?
      (reduce into [entry] (map-indexed child-entries (children item)))
      [entry])))

(defn ^:private visible-entries [widget-state options items]
  (let [open (:open widget-state #{})
        root-entries (fn [i item] (item-entries options open [i] item))]
    (reduce into [] (map-indexed root-entries items))))

(defn ^:private item-text [{:keys [text]} item]
  (str (if text (text item) item)))

(defn ^:private entry-row [options {:keys [item path open?]}]
  (let [indent-cols (* 2 (dec (count path)))
        indent (apply str (repeat indent-cols " "))
        mark (cond
               open? "▾ "
               (can-open? options item) "▸ "
               :else "  ")]
    [{:text (str indent mark (item-text options item))}]))

(defn ^:private list-options [options]
  (assoc (select-keys options [:scrollbar :style]) :row #(entry-row options %)))

(defn bindings [widget-state options items size]
  (let [list-entries (visible-entries widget-state options items)
        list-bindings (list/bindings widget-state (list-options options) list-entries size)]
    (into list-bindings
          [[:open ["<right>" "l"] "open"]
           [:close ["<left>" "h"] "close"]
           [:toggle ["RET"] "open or close"]])))

(defn step [widget-state options items size [tag :as event]]
  (let [open (:open widget-state #{})
        list-entries (visible-entries widget-state options items)
        {:keys [item path open?] :as entry} (list/selected-item widget-state list-entries)
        selected-can-open? (and entry (can-open? options item))
        opened (assoc widget-state :open (conj open path))
        closed (assoc widget-state :open (disj open path))]
    (case tag
      :open (if selected-can-open? opened widget-state)
      :close closed
      :toggle (cond
                open? closed
                selected-can-open? opened
                :else widget-state)
      (list/step widget-state (list-options options) list-entries size event))))

(defn render [widget-state options items size]
  (let [list-entries (visible-entries widget-state options items)]
    (list/render widget-state (list-options options) list-entries size)))

(defn selected-item [widget-state options items]
  (:item (list/selected-item widget-state (visible-entries widget-state options items))))

(defn reports [before after options items _size _event]
  (let [item-before (selected-item before options items)
        item-after (selected-item after options items)
        changed? (not= item-before item-after)
        opened? (> (count (:open after)) (count (:open before)))]
    (cond-> {}
      changed? (assoc :change-tag item-after)
      opened? (assoc :open-tag item-after))))

(def widget
  {:bindings bindings
   :step step
   :render render
   :reports reports})
