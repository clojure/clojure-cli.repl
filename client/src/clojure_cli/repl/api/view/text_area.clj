(ns clojure-cli.repl.api.view.text-area
  (:require
    [clojure.string :as str]
    [clojure-cli.repl.api.view.field :as field]
    [clojure-cli.repl.api.view.layout :as layout]))

(set! *warn-on-reflection* true)

(defn bindings [widget-state options content size]
  (into [[:newline ["RET"]]
         [:up ["<up>" "C-p"]]
         [:down ["<down>" "C-n"]]]
        (field/bindings widget-state options content size)))

(defn ^:private line-rows [text line-boundaries cols]
  (let [line-end (last line-boundaries)]
    (loop [start (first line-boundaries)
           rows []]
      (let [fits? (fn [end] (<= (layout/text-width (subs text start end)) cols))
            ends (drop-while #(< % start) line-boundaries)
            widest-end (last (take-while fits? ends))
            one-grapheme-end (or (second ends) line-end)
            end (max widest-end one-grapheme-end)
            more-rows? (< end line-end)
            room-for-cursor? (< (layout/text-width (subs text start end)) cols)]
        (cond
          more-rows? (recur end (conj rows [start end]))
          room-for-cursor? (conj rows [start end])
          :else (conj rows [start end] [end end]))))))

(defn ^:private text-rows [text cols]
  (let [lines (str/split text #"\n" -1)
        line-starts (reductions + 0 (map #(inc (count %)) lines))
        rows-of-line (fn [line line-start]
                       (let [line-boundaries (map #(+ line-start %) (layout/grapheme-boundaries line))]
                         (line-rows text line-boundaries cols)))]
    (reduce into [] (map rows-of-line lines line-starts))))

(defn ^:private cursor-row [rows-of-text cursor]
  (let [starts-up-to-cursor (take-while #(<= % cursor) (map first rows-of-text))]
    (dec (count starts-up-to-cursor))))

(defn ^:private last-cursor-index [text rows-of-text row]
  (let [[_ end] (nth rows-of-text row)
        [next-start] (get rows-of-text (inc row))
        wrapped? (= end next-start)
        boundary-before-end (last (filter #(< % end) (layout/grapheme-boundaries text)))]
    (if wrapped? boundary-before-end end)))

(defn ^:private cursor-into-range [widget-state {:keys [rows cols]}]
  (let [{:keys [text cursor offset] :or {text "" cursor 0 offset 0}} widget-state
        boundary-up-to-cursor (last (filter #(<= % cursor) (layout/grapheme-boundaries text)))
        cursor-in-text (or boundary-up-to-cursor 0)
        row (cursor-row (text-rows text cols) cursor-in-text)
        lowest-offset (max 0 (- row (dec rows)))
        offset-in-range (max lowest-offset (min offset row))]
    (assoc widget-state :text text :cursor cursor-in-text :offset offset-in-range)))

(defn ^:private move-rows [{:keys [text cursor] :as widget-state} {:keys [cols]} row-change]
  (let [rows-of-text (text-rows text cols)
        row (cursor-row rows-of-text cursor)
        [start] (nth rows-of-text row)
        cursor-col (layout/text-width (subs text start cursor))
        last-row (dec (count rows-of-text))
        target-row (max 0 (min (+ row row-change) last-row))
        [target-start] (nth rows-of-text target-row)
        last-index (last-cursor-index text rows-of-text target-row)
        at-col? (fn [index] (>= (layout/text-width (subs text target-start index)) cursor-col))
        row-indexes (filter #(and (<= target-start %) (< % last-index)) (layout/grapheme-boundaries text))
        index-at-col (first (filter at-col? row-indexes))]
    (assoc widget-state :cursor (or index-at-col last-index))))

(defn step [widget-state options content {:keys [cols] :as size} [tag value :as event]]
  (let [{:keys [text cursor] :as in-range} (cursor-into-range widget-state size)
        rows-of-text (text-rows text cols)
        row (cursor-row rows-of-text cursor)
        [row-start row-end] (nth rows-of-text row)
        stepped (case tag
                  :newline (field/step in-range options content size [:char "\n"])
                  :paste (field/step in-range options content size [:char value])
                  :up (move-rows in-range size -1)
                  :down (move-rows in-range size 1)
                  :home (assoc in-range :cursor row-start)
                  :end (assoc in-range :cursor (last-cursor-index text rows-of-text row))
                  :kill (assoc in-range :text (str (subs text 0 cursor) (subs text row-end)))
                  (field/step in-range options content size event))]
    (cursor-into-range stepped size)))

(def default-style
  {:text {}
   :cursor {:inverse true}})

(defn ^:private cursor-row-segments [text cursor style [start end]]
  (let [padded (str (subs text start end) " ")
        cursor-index (- cursor start)
        cursor-end (first (filter #(> % cursor-index) (layout/grapheme-boundaries padded)))]
    [{:text (subs padded 0 cursor-index) :style (:text style)}
     {:text (subs padded cursor-index cursor-end) :style (:cursor style)}
     {:text (subs padded cursor-end) :style (:text style)}]))

(defn render [widget-state {:keys [focused] :as options} _content {:keys [rows cols] :as size}]
  (let [{:keys [text cursor offset]} (cursor-into-range widget-state size)
        style (merge default-style (:style options))
        rows-of-text (text-rows text cols)
        row-of-cursor (cursor-row rows-of-text cursor)
        plain-row (fn [[start end]] [{:text (subs text start end) :style (:text style)}])
        plain-rows (mapv plain-row rows-of-text)
        cursor-segments (cursor-row-segments text cursor style (nth rows-of-text row-of-cursor))
        all-rows (if focused (assoc plain-rows row-of-cursor cursor-segments) plain-rows)]
    (vec (take rows (drop offset all-rows)))))

(defn state [text]
  {:text text :cursor 0})

(defn text [widget-state]
  (field/text widget-state))

(def widget
  {:bindings bindings
   :step step
   :render render
   :reports field/reports
   :takes-text true})
