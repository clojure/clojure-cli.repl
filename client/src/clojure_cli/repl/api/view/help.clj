(ns clojure-cli.repl.api.view.help
  (:require
    [clojure.string :as str]
    [clojure-cli.repl.api.view.layout :as layout]))

(set! *warn-on-reflection* true)

(def default-style
  {:key {}
   :description {:faint true}})

(defn key-display
  "Returns key-string as shown in help."
  [key-string]
  (get {"<up>" "↑" "<down>" "↓" "<left>" "←" "<right>" "→"
        "<home>" "home" "<end>" "end" "<backtab>" "shift-tab"
        "RET" "⏎" "SPC" "space" "ESC" "esc" "TAB" "tab" "DEL" "del"}
       key-string
       key-string))

(defn ^:private description-groups [bindings]
  (let [description-of (fn [[_ _ description]] description)
        described (filter description-of bindings)
        by-description (group-by description-of described)]
    (map (fn [description] [description (by-description description)])
         (distinct (map description-of described)))))

(defn footer
  "Returns a row of key hints, one per description."
  ([bindings] (footer bindings nil))
  ([bindings options]
   (let [style (merge default-style (:style options))
         separator {:text " · " :style (:description style)}
         hint (fn [[description described]]
                (let [first-keys (map (fn [[_ key-strings]] (key-display (first key-strings))) described)]
                  [{:text (str/join " " first-keys) :style (:key style)}
                   {:text (str " " description) :style (:description style)}]))]
     (->> (description-groups bindings)
          (map hint)
          (interpose [separator])
          (reduce into [])))))

(defn rows
  "Returns a row per binding with its keys and description or tag name."
  ([bindings] (rows bindings nil))
  ([bindings options]
   (let [style (merge default-style (:style options))
         description-counts (frequencies (keep (fn [[_ _ description]] description) bindings))
         keys-text (fn [[_ key-strings]] (str/join " " (map key-display key-strings)))
         key-width (reduce max 0 (map #(layout/text-width (keys-text %)) bindings))]
     (mapv (fn [[tag _ description :as binding]]
             (let [text (keys-text binding)
                   padding (apply str (repeat (- (+ key-width 3) (layout/text-width text)) " "))]
               [{:text (str text padding) :style (:key style)}
                {:text (if (= 1 (description-counts description)) description (name tag)) :style (:description style)}]))
           bindings))))

(defn render [_widget-state {:keys [bindings style]} _content _size]
  [(footer bindings {:style style})])

(def widget
  {:render render})
