(ns clojure-cli.repl.inspector
  (:require
    [clojure.edn :as edn]
    [clojure.string :as str]
    [clojure-cli.repl.nrepl :as nrepl]
    [clojure-cli.repl.api.session :as session]
    [clojure-cli.repl.api.view :as view]
    [clojure-cli.repl.api.view.field :as field]
    [clojure-cli.repl.api.view.layout :as layout]
    [clojure-cli.repl.api.view.viewport :as viewport]))

(set! *warn-on-reflection* true)

(defn inspect-op [message]
  (edn/read-string (:view (nrepl/request @session/session message))))

(defn breadcrumb [path info cols]
  (let [gap "  "
        path-width (max 1 (- cols (count info) (count gap))) ;; info could be longer than the path
        path (if (> (count path) path-width)
               (str "…" (subs path (inc (- (count path) path-width))))
               path)]
    [{:text path :style {:fg :cyan :bold true}}
     {:text (str gap info) :style {:faint true}}]))

(defn entry-rows [entries cursor]
  (map-indexed (fn [i entry] [{:text entry :style (when (= i cursor) {:inverse true})}]) entries))

(defn browse-bindings [{{:keys [entries meta-action alt-view]} :view}]
  (let [navigation [[:out ["<left>" "h"] "navigate"]
                    [:down ["<down>" "j"] "navigate"]
                    [:up ["<up>" "k"] "navigate"]
                    [:in ["<right>" "l" "RET"] "navigate"]
                    [:page-down ["SPC" "C-d"]]
                    [:page-up ["b" "C-u"]]]
        back [[:out ["<left>" "h"] "back"]]
        actions (cond-> [[:def ["d"] "def"]]
                  meta-action (conj [:meta ["m"] meta-action])
                  alt-view (conj [:view ["v"] alt-view]))
        common [[:quit ["q"] "quit"]]]
    (concat (if (seq entries) navigation back) actions common)))

(defn bindings [{:keys [naming] :as state}]
  (if naming
    [[:submit ["RET"]]
     [:cancel ["ESC"]]
     [:keep-focus ["TAB" "<backtab>"]]]
    (browse-bindings state)))

(defn screen-node [{:keys [view cursor leaf-rows]} {:keys [cols]} footer]
  (let [{:keys [path info header entries]} view]
    [:vertical {}
     [:rows {:length 1} [(breadcrumb path info cols)]]
     [:rows {:length 1} [[{:text header :style {:bold true}}]]]
     (if leaf-rows
       [:viewport {:state-path [:leaf-scroll]} leaf-rows]
       [:rows {} (entry-rows entries cursor)])
     [:rows {:length 1} []]
     footer]))

(defn body-size [state size]
  (let [[_ _ body] (layout/sizes (screen-node state size [:rows {:length 1} []]) size)]
    body))

(defn entries-range [{:keys [start total entries]}]
  (str (inc start) "-" (+ start (count entries)) " of " total))

(defn leaf-cols-range [{:keys [leaf-scroll leaf-rows] :as state} size]
  (let [{:keys [col-from col-to widest]} (viewport/position leaf-scroll {} leaf-rows (body-size state size))]
    (str "cols " col-from "-" col-to " of " widest)))

(defn visible-range [{:keys [view leaf-rows] :as state} size]
  (cond
    (seq (:entries view)) (entries-range view)
    leaf-rows (leaf-cols-range state size)))

(defn footer [{:keys [note naming] :as state} size]
  (let [range-text (some-> (visible-range state size) (str "  "))]
    (cond
      naming [:field {:length 1 :state-path [:naming] :prompt "def as: " :style {:prompt {:faint true}}}]
      note [:rows {:length 1} [[{:text note :style {:faint true}}]]]
      range-text [:horizontal {:length 1}
                  [:rows {:length (layout/text-width range-text)} [[{:text range-text :style {:faint true}}]]]
                  [:help {:fill 1}]]
      :else [:help {:length 1}])))

(defn render [state size]
  (screen-node state size (footer state size)))

(defn leaf-rows [leaf]
  (map (fn [line] [{:text line}]) (str/split-lines leaf)))

(defn with-view [state view]
  (assoc state
         :view view
         :leaf-scroll nil
         :leaf-rows (some-> (:leaf view) leaf-rows)))

(defn naming-step [{:keys [naming] :as state} [tag]]
  (let [name-text (field/text naming)
        closed (assoc state :naming nil :focus nil)]
    (case tag
      :submit (if (seq name-text)
                (let [result (inspect-op {:op "inspect-def" :name name-text})
                      note (or (:note result) (str "def'd " (:defd result)))]
                  (assoc (with-view closed result) :note note))
                closed)
      :cancel closed
      state)))

(defn init [size]
  (let [body (body-size {} size)]
    (with-view {:cursor 0}
               (inspect-op {:op "inspect-start" :rows (max 1 (:rows body)) :cols (:cols body)}))))

(defn step [{:keys [view cursor naming] :as state} [tag :as tagged-vector]]
  (if naming
    (naming-step state tagged-vector)
    (let [n (count (:entries view))
          start (or (:start view) 0)
          total (or (:total view) 0)
          page (fn [delta] (inspect-op {:op "inspect-page" :delta delta}))
          show (fn [view cursor note] (assoc (with-view state view) :cursor cursor :note note))
          move (fn [cursor] (assoc state :cursor cursor :note nil))]
      (case tag
        :down (cond
                (< (inc cursor) n) (move (inc cursor))
                (< (+ start n) total) (show (page 1) 0 nil)
                :else (move cursor))
        :up (cond
              (pos? cursor) (move (dec cursor))
              (pos? start) (let [prev (page -1)] (show prev (dec (count (:entries prev))) nil))
              :else (move cursor))
        :in (if (pos? n)
              (show (inspect-op {:op "inspect-in" :idx (+ start cursor)}) 0 nil)
              (move cursor))
        :out (let [new-view (inspect-op {:op "inspect-out"})]
               (show new-view (:cursor new-view 0) nil))
        :page-down (show (page 1) 0 nil)
        :page-up (show (page -1) 0 nil)
        :meta (let [new-view (inspect-op {:op "inspect-toggle-meta" :cursor cursor})]
                (show new-view (:cursor new-view 0) (:note new-view)))
        :view (let [new-view (inspect-op {:op "inspect-toggle-table"})]
                (show new-view cursor (:note new-view)))
        :def (assoc state :naming {:text "" :cursor 0} :focus [:naming] :note nil)
        :quit (view/close nil)
        state))))

(defn inspect []
  (view/run {:init init
             :bindings bindings
             :render render
             :step step}))
