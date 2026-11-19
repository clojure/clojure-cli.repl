(ns clojure-cli.repl.api.view.field
  (:require
    [clojure.string :as str]
    [clojure-cli.repl.api.view.layout :as layout]))

(set! *warn-on-reflection* true)

(defn bindings [_widget-state _options _content _size]
  [[:left ["<left>" "C-b"]]
   [:right ["<right>" "C-f"]]
   [:home ["<home>" "C-a"]]
   [:end ["<end>" "C-e"]]
   [:backspace ["DEL" "C-h"]]
   [:delete ["C-d"]]
   [:kill ["C-k"]]])

(defn ^:private cursor-into-range [{:keys [text cursor] :or {text "" cursor 0} :as widget-state}]
  (let [boundary-up-to-cursor (last (filter #(<= % cursor) (layout/grapheme-boundaries text)))]
    (assoc widget-state :text text :cursor (or boundary-up-to-cursor 0))))

(defn ^:private edit [{:keys [text cursor] :as in-range} [tag value]]
  (let [before (subs text 0 cursor)
        after (subs text cursor)
        boundaries (layout/grapheme-boundaries text)
        boundary-before (or (last (filter #(< % cursor) boundaries)) 0)
        boundary-after (or (first (filter #(> % cursor) boundaries)) (count text))
        insert (fn [s] (assoc in-range :text (str before s after) :cursor (+ cursor (count s))))]
    (case tag
      :char (insert value)
      :paste (insert (str/replace value "\n" " "))
      :left (assoc in-range :cursor boundary-before)
      :right (assoc in-range :cursor boundary-after)
      :home (assoc in-range :cursor 0)
      :end (assoc in-range :cursor (count text))
      :backspace (assoc in-range :text (str (subs text 0 boundary-before) after) :cursor boundary-before)
      :delete (assoc in-range :text (str before (subs text boundary-after)))
      :kill (assoc in-range :text before)
      in-range)))

(defn ^:private start-of-match?
  "True when the text matches the pattern or more text can give a match."
  [pattern text]
  (let [matcher (re-matcher pattern text)]
    (or (.matches matcher) (.hitEnd matcher))))

(defn step [widget-state {:keys [pattern]} _content _size event]
  (let [in-range (cursor-into-range widget-state)
        edited (edit in-range event)
        rejected? (and pattern (not (start-of-match? pattern (:text edited))))]
    (if rejected? in-range edited)))

(def default-style
  {:prompt {}
   :text {}
   :cursor {:inverse true}})

(defn render [widget-state {:keys [prompt focused style]} _content {:keys [cols]}]
  (let [{:keys [text cursor]} (cursor-into-range widget-state)
        style (merge default-style style)
        prompt-segments (if prompt [{:text prompt :style (:prompt style)}] [])
        text-cols (- cols (layout/text-width (str prompt)))
        padded (str text " ")
        boundaries (layout/grapheme-boundaries padded)
        cursor-end (first (filter #(> % cursor) boundaries))
        fits? (fn [start] (<= (layout/text-width (subs padded start cursor-end)) text-cols))
        first-visible (or (first (filter fits? (filter #(< % cursor) boundaries))) cursor)]
    [(into prompt-segments
           (if focused
             [{:text (subs padded first-visible cursor) :style (:text style)}
              {:text (subs padded cursor cursor-end) :style (:cursor style)}
              {:text (subs padded cursor-end) :style (:text style)}]
             [{:text text :style (:text style)}]))]))

(defn state [text]
  {:text text :cursor (count text)})

(defn text [widget-state]
  (:text widget-state ""))

(defn reports [before after _options _content _size _event]
  (let [text-before (text before)
        text-after (text after)]
    (when (not= text-before text-after)
      {:change-tag text-after})))

(def widget
  {:bindings bindings
   :step step
   :render render
   :reports reports
   :takes-text true})
