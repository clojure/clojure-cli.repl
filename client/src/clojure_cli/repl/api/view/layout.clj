(ns clojure-cli.repl.api.view.layout
  (:require
    [clojure.string :as str])
  (:import
    [java.text BreakIterator]
    [org.jline.utils AttributedString]))

(set! *warn-on-reflection* true)

(defn text-width
  "Returns the number of terminal columns text takes up."
  [text]
  (.columnLength (AttributedString. (str text))))

(defn grapheme-boundaries
  "Returns the indexes of the grapheme boundaries in text."
  [text]
  (let [iterator (doto (BreakIterator/getCharacterInstance) (.setText ^String text))]
    (loop [boundaries [(.first iterator)]]
      (let [boundary (.next iterator)]
        (if (= boundary BreakIterator/DONE)
          boundaries
          (recur (conj boundaries boundary)))))))

(defn ^:private column-subs [text start end]
  (str (.columnSubSequence (AttributedString. (str text)) start end)))

(defn ^:private clip [text cols]
  (column-subs text 0 cols))

(defn ^:private repeat-str [n text]
  (apply str (repeat n text)))

(defn row-width
  "Returns the number of terminal columns a row of segments takes up."
  [row]
  (reduce + (map #(text-width (:text %)) row)))

(defn clip-row [row cols]
  (reduce (fn [clipped segment]
            (let [room (- cols (row-width clipped))]
              (if (<= (text-width (:text segment)) room)
                (conj clipped segment)
                (reduced (conj clipped (assoc segment :text (clip (:text segment) room)))))))
          []
          row))

(defn ^:private splits-wide-char? [text col]
  (< (text-width (clip text col)) col))

(defn drop-cols
  "Returns row without its first cols columns. A wide character cut in half becomes a space."
  [[segment & more :as row] cols]
  (let [text (:text segment)
        width (text-width text)]
    (cond
      (or (nil? segment) (zero? cols)) (vec row)
      (<= width cols) (recur more (- cols width))
      :else (let [kept (if (splits-wide-char? text cols)
                         (str " " (column-subs text (inc cols) width))
                         (column-subs text cols width))]
              (into [(assoc segment :text kept)] more)))))

(defn ^:private row-text [row]
  (apply str (map :text row)))

(defn ^:private first-row-width [row cols]
  (let [fits-on-row (clip (row-text row) (inc cols))
        space-index (str/last-index-of fits-on-row " ")
        before-space (if space-index (subs fits-on-row 0 space-index) "")]
    (if (str/blank? before-space)
      cols
      (text-width before-space))))

(defn wrap-row
  "Returns row split at spaces into rows of at most cols columns."
  [row cols]
  (let [wrap-cols (max 2 cols)]
    (loop [wrapped []
           remaining row]
      (let [first-row (clip-row remaining (first-row-width remaining wrap-cols))
            rest-of-row (drop-cols remaining (row-width first-row))
            at-space? (str/starts-with? (row-text rest-of-row) " ")
            after-break (if at-space? (drop-cols rest-of-row 1) rest-of-row)
            fits? (<= (row-width remaining) wrap-cols)]
        (if fits?
          (conj wrapped remaining)
          (recur (conj wrapped first-row) after-break))))))

(defn pad-row
  "Returns row padded with spaces to cols columns."
  [row cols]
  (let [width (row-width row)]
    (if (< width cols)
      (conj row {:text (repeat-str (- cols width) " ")})
      row)))

(defn ^:private fit [content {:keys [rows cols]}]
  (let [visible-rows (vec (take rows content))
        blank-rows (repeat (- rows (count visible-rows)) [])]
    (mapv #(pad-row (clip-row % cols) cols) (into visible-rows blank-rows))))

(defn ^:private child-nodes [children]
  (let [nodes-of (fn [child] (if (seq? child) child [child]))]
    (remove nil? (mapcat nodes-of children))))

(defn ^:private valid-node-parts [[tag options & arguments :as node]]
  (let [border (:border options)
        no-options? (not (map? options))
        bad-border? (and (some? border) (not (map? border)))
        horizontal-or-vertical? (#{:horizontal :vertical} tag)]
    (cond
      no-options? (throw (ex-info (str "clojure-cli.repl: node " (pr-str tag) " has no options map") {:node node}))
      bad-border? (throw (ex-info (str "clojure-cli.repl: node " (pr-str tag) " :border must be a map") {:node node}))
      horizontal-or-vertical? [tag options (child-nodes arguments)]
      :else [tag options arguments])))

(defn ^:private node-parts [node]
  (when (vector? node) (valid-node-parts node)))

(defn ^:private has-children? [tag]
  (#{:horizontal :vertical :overlay} tag))

(defn ^:private constraint [options]
  (let [size-options (select-keys options [:length :percent :min :fill])]
    (case (count size-options)
      0 [:fill 1]
      1 (first size-options)
      (throw (ex-info "clojure-cli.repl: more than one size" {:options options})))))

(defn ^:private starting-cells [[tag amount] available-cells]
  (case tag
    :length amount
    :percent (quot (* available-cells amount) 100)
    :min amount
    :fill 0))

(defn ^:private shares [[tag amount]]
  (case tag
    :fill amount
    :min 1
    0))

(defn ^:private split-free-cells [free-cells shares-per-part]
  (let [total-shares (reduce + shares-per-part)
        running-totals (reductions + 0 shares-per-part)
        cells-for-shares (fn [share-count] (quot (* free-cells share-count) total-shares))]
    (if (zero? total-shares)
      (map (constantly 0) shares-per-part)
      (let [used-so-far (map cells-for-shares running-totals)]
        (map - (rest used-so-far) used-so-far)))))

(defn ^:private percent-cells [parts available-cells]
  (let [percents (map (fn [[tag amount]] (if (= tag :percent) amount 0)) parts)
        cells-up-to (fn [percent] (quot (* available-cells percent) 100))
        ends (map cells-up-to (reductions + 0 percents))]
    (map - (rest ends) ends)))

(defn ^:private grow [parts available-cells]
  (let [cells-for-part (fn [[tag :as part] cells-for-percent]
                         (if (= tag :percent)
                           cells-for-percent
                           (starting-cells part available-cells)))
        starting-cells-per-part (mapv cells-for-part parts (percent-cells parts available-cells))
        free-cells (max 0 (- available-cells (reduce + starting-cells-per-part)))]
    (mapv + starting-cells-per-part (split-free-cells free-cells (map shares parts)))))

(defn ^:private cut-from-end [cells-per-part available-cells]
  (let [starting-cell-positions (reductions + 0 cells-per-part)]
    (mapv (fn [cells starting-cell-position]
            (let [cells-remaining (max 0 (- available-cells starting-cell-position))]
              (min cells cells-remaining)))
          cells-per-part
          starting-cell-positions)))

(defn divide
  "Returns the cells that each options map gets from cells."
  [cells options-per-part]
  (let [parts (map constraint options-per-part)]
    (cut-from-end (grow parts cells) cells)))

(defn ^:private top-cells [size-option available-cells]
  (let [[tag :as constraint] (when (map? size-option) (first size-option))
        valid? (and (= 1 (count size-option)) (#{:length :percent} tag))]
    (if valid?
      (min available-cells (starting-cells constraint available-cells))
      (throw (ex-info (str "clojure-cli.repl: unknown overlay size " (pr-str size-option)) {:size size-option})))))

(defn ^:private draw-border? [{:keys [border]} {:keys [rows cols]}]
  (and border (>= rows 3) (>= cols 3)))

(defn ^:private inside-border [options {:keys [rows cols] :as size}]
  (if (draw-border? options size)
    {:rows (- rows 2) :cols (- cols 2)}
    size))

(defn ^:private pane-at? [options pane-path]
  (and (some? pane-path) (= pane-path (:state-path options))))

(defn ^:private holds-pane? [node pane-path]
  (let [[tag options children] (node-parts node)]
    (if (has-children? tag)
      (some #(holds-pane? % pane-path) children)
      (pane-at? options pane-path))))

(defn with-focus [node pane-path]
  (let [[tag options children] (node-parts node)
        scroll-options (if (:scroll options) (assoc options :focus pane-path) options)
        below (:below options)
        overlay-below? (and (= tag :overlay) below)]
    (cond
      overlay-below? (let [[base top] children]
                       [tag options (with-focus base below) (with-focus top pane-path)])
      (has-children? tag) (into [tag scroll-options] (map #(with-focus % pane-path) children))
      :else node)))

(defn ^:private scrolled-cells [cells-per-child focused-child cells]
  (let [starts (reductions + 0 cells-per-child)
        focused-end (nth starts (inc focused-child))
        too-far? (fn [start] (> (- focused-end start) cells))
        hidden-children (count (take-while too-far? (take focused-child starts)))
        visible-cells (into (vec (repeat hidden-children 0)) (subvec cells-per-child hidden-children))]
    (cut-from-end visible-cells cells)))

(defn ^:private child-sizes [tag options children {:keys [rows cols] :as size}]
  (if (= tag :overlay)
    [size {:rows (top-cells (:rows options) rows)
           :cols (top-cells (:cols options) cols)}]
    (let [node-options (fn [node] (second (node-parts node)))
          horizontal? (= tag :horizontal)
          available-cells (if horizontal? cols rows)
          options-per-child (map node-options children)
          focused-child (count (take-while #(not (holds-pane? % (:focus options))) children))
          focus-inside? (< focused-child (count children))
          cells-per-part (if focus-inside?
                           (scrolled-cells (grow (map constraint options-per-child) available-cells) focused-child available-cells)
                           (divide available-cells options-per-child))]
      (mapv (fn [cells] (if horizontal? {:rows rows :cols cells} {:rows cells :cols cols})) cells-per-part))))

(defn sizes
  "Returns the size render gives each child of node."
  [node size]
  (let [[tag options children] (valid-node-parts node)]
    (child-sizes tag options children (inside-border options size))))

(defn ^:private child-places [tag options children {:keys [row col] :as place}]
  (let [border-cells (if (draw-border? options place) 1 0)
        first-row (+ row border-cells)
        first-col (+ col border-cells)
        horizontal? (= tag :horizontal)
        sizes-per-child (child-sizes tag options children (inside-border options place))
        starts (reductions + 0 (map (if horizontal? :cols :rows) sizes-per-child))
        child-place (fn [child-size start]
                      (if horizontal?
                        (assoc child-size :row first-row :col (+ first-col start))
                        (assoc child-size :row (+ first-row start) :col first-col)))]
    (map child-place sizes-per-child starts)))

(defn ^:private top-position [options pane base-size top-size]
  (let [{:keys [row col rows]} pane
        centered? (nil? pane)
        free-rows (- (:rows base-size) (:rows top-size))
        free-cols (- (:cols base-size) (:cols top-size))
        row-below (when pane (+ row rows))
        row-above (when pane (max 0 (- row (:rows top-size))))
        first-col (when pane (min (+ col (:indent options 0)) free-cols))
        fits-below? (and pane (<= row-below free-rows))]
    (cond
      centered? {:row (quot free-rows 2) :col (quot free-cols 2)}
      fits-below? {:row row-below :col first-col}
      :else {:row row-above :col first-col})))

(defn ^:private pane-place [node place pane-path]
  (let [[tag options children] (node-parts node)]
    (cond
      (= tag :overlay) (let [[base top] children
                             [base-place top-size] (child-places tag options children place)
                             pane-below (pane-place base (assoc base-place :row 0 :col 0) (:below options))
                             position (top-position options pane-below base-place top-size)
                             top-row (+ (:row base-place) (:row position))
                             top-col (+ (:col base-place) (:col position))]
                         (or (pane-place base base-place pane-path)
                             (pane-place top (assoc top-size :row top-row :col top-col) pane-path)))
      (has-children? tag) (let [places (child-places tag options children place)]
                            (some identity (map #(pane-place %1 %2 pane-path) children places)))
      :else (when (pane-at? options pane-path) place))))

(defn ^:private unknown-node [node]
  (throw (ex-info (str "clojure-cli.repl: unknown layout node " (pr-str (if (vector? node) (first node) node))) {:node node})))

(defn widgets
  "Returns {:node widget-node :size size} for each widget node in node, in
   layout order. size is the size render gives the widget. A widget in the
   base of an overlay also has :covered true."
  [node size]
  (let [[tag options arguments] (node-parts node)
        content-size (inside-border options size)]
    (case tag
      :rows []
      (:horizontal :vertical) (vec (mapcat widgets arguments (child-sizes tag options arguments content-size)))
      :overlay (let [[base top] arguments
                     [base-size top-size] (child-sizes tag options arguments content-size)
                     covered (map #(assoc % :covered true) (widgets base base-size))]
                 (into (vec covered) (widgets top top-size)))
      (if (vector? node)
        [{:node node :size content-size}]
        (unknown-node node)))))

(defn update-widgets
  "Returns node with f applied to each widget node in it."
  [node f]
  (let [[tag options children] (node-parts node)
        widget-node? (and (vector? node) (not (has-children? tag)) (not= tag :rows))]
    (cond
      (has-children? tag) (into [tag options] (map #(update-widgets % f) children))
      widget-node? (f node)
      :else node)))

(def ^:private line-characters
  {:single {:top-left "┌" :top-right "┐" :bottom-left "└" :bottom-right "┘" :horizontal "─" :vertical "│"}
   :double {:top-left "╔" :top-right "╗" :bottom-left "╚" :bottom-right "╝" :horizontal "═" :vertical "║"}
   :rounded {:top-left "╭" :top-right "╮" :bottom-left "╰" :bottom-right "╯" :horizontal "─" :vertical "│"}
   :heavy {:top-left "┏" :top-right "┓" :bottom-left "┗" :bottom-right "┛" :horizontal "━" :vertical "┃"}})

(defn ^:private border-characters [line]
  (or (line-characters line)
      (throw (ex-info (str "clojure-cli.repl: unknown border line " (pr-str line)) {:line line}))))

(defn ^:private draw-border [{:keys [title title-style style line] :or {line :single}} inside {:keys [cols]}]
  (let [{:keys [top-left top-right bottom-left bottom-right horizontal vertical]} (border-characters line)
        inner-cols (- cols 2)
        clipped-title (clip (if title (str " " title " ") "") inner-cols)
        top [{:text top-left :style style}
             {:text clipped-title :style (or title-style style)}
             {:text (str (repeat-str (- inner-cols (text-width clipped-title)) horizontal) top-right) :style style}]
        bottom [{:text (str bottom-left (repeat-str inner-cols horizontal) bottom-right) :style style}]
        side {:text vertical :style style}]
    (-> [top]
        (into (map (fn [row] (-> [side] (into row) (conj side))) inside))
        (conj bottom))))

(defn ^:private stack [blocks]
  (reduce into [] blocks))

(defn ^:private side-by-side [blocks]
  (reduce (fn [joined block] (mapv into joined block)) (first blocks) (rest blocks)))

(defn ^:private overlay [base-rows top-rows top-size {first-row :row first-col :col}]
  (let [end-col (+ first-col (:cols top-size))]
    (mapv (fn [i base-row]
            (let [top-row (get top-rows (- i first-row))
                  left (pad-row (clip-row base-row first-col) first-col)
                  right (drop-cols base-row end-col)]
              (if top-row
                (-> left (into top-row) (into right))
                base-row)))
          (range)
          base-rows)))

(defn render
  "Renders a layout node into exactly size {:rows n :cols n}. For example,

     (render [:vertical {}
              [:rows {:length 1} [title]]
              [:rows {:border {:title \"Body\"}} body]]
             {:rows 24 :cols 80})

   A one row title on top of the body. The body fills the remaining 23 rows
   and is drawn inside a border. render-widget is a function of a widget
   node and its size returning its rows."
  ([node size] (render node size nil))
  ([node size render-widget]
   (let [[tag options arguments] (node-parts node)
         content-size (inside-border options size)
         render-child (fn [child child-size] (render child child-size render-widget))
         content (case tag
                   :rows (fit (first arguments) content-size)
                   (:horizontal :vertical) (let [children (map render-child arguments (child-sizes tag options arguments content-size))]
                                             (fit (if (= tag :horizontal) (side-by-side children) (stack children)) content-size))
                   :overlay (let [[base top] arguments
                                  [base-size top-size] (child-sizes tag options arguments content-size)
                                  pane-below (pane-place base (assoc base-size :row 0 :col 0) (:below options))]
                              (overlay (render-child base base-size) (render-child top top-size) top-size
                                       (top-position options pane-below base-size top-size)))
                   (if (and render-widget (vector? node))
                     (fit (render-widget node content-size) content-size)
                     (unknown-node node)))]
     (if (draw-border? options size)
       (draw-border (:border options) content size)
       content))))
