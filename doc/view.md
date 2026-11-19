# Views

A view is a full screen UI in the terminal. The inspector, the config editor,
and the command browser are views, and you can write your own with
`clojure-cli.repl.api.view`.

## Your first view

A view runs in the client. To eval code there from your editor, set
`:client-port` and restart the REPL:

```clojure
;; .cljconf/org.clojure/clojure-cli.repl.edn
{:client-port 7889}
```

Connect your editor to that port and eval this namespace:

```clojure
(ns dev.fruit
  (:require
    [clojure-cli.repl.api.view :as view]
    [clojure-cli.repl.api.view.list :as list]))

(def fruits ["apple" "banana" "cherry"])

(defn render [state _size]
  (let [picked-row [{:text (:picked state)}]]
    [:vertical {}
     [:list {:state-path [:fruits] :border {:title "Fruits"}} fruits]
     [:rows {:length 3 :border {:title "Picked"}} [picked-row]]
     [:help {:length 1}]]))

(defn step [state [tag]]
  (case tag
    :pick (assoc state :picked (list/selected-item (:fruits state) fruits))
    :quit (view/close nil)
    state))

(defn show []
  (view/run {:bindings [[:pick ["RET"] "pick"]
                        [:quit ["ESC"] "quit"]]
             :interval (constantly 200)
             :step #'step
             :render #'render}))

(comment
  (def running (future (show)))
  @running)
```

Eval `(def running ...)` to open the view in the terminal. Then add an item to
`fruits` and eval that `def`. The open view shows the new item, because the
`:interval` draws the view again every 200 ms.

`show` returns when the view closes, so the future lets you eval other forms
while the view is open. When a view does not open, `@running` shows the error.
A `println` in a view shows after the view closes.

The view state is one map that holds all the data of a view. `render` turns it
into a layout, and `step` returns the next view state for each event. The list
keeps its selected row in the view state at its `:state-path`, `[:fruits]`. On
`RET`, `step` puts the selected fruit in the view state at `:picked`, and
`render` shows it under the list.

## The view map

`(view/run view-map)` shows a view. `view-map` has these keys. On this page, a
key is optional unless it says "Required".

* `:render`: Required. A function of the state and the size `{:rows n :cols n}`. Returns a [layout](#layout) node.
* `:step`: Required. A function of the state and an [event](#events). Returns the next state, or `(view/close value)` to end the view.
* `:bindings`: A vector of `[tag key-strings description]`. For keys that change with the state,
  a function of the state that returns the vector.
  Each tag and each [key string](keys.md#key-strings) is used once. A binding with no description is not shown in the help.
* `:init`: The first state, or a function of the size that returns it. `{}` by default.
* `:interval`: A function of the state that returns the milliseconds
  between [`:tick` events](#events), or `nil` for no ticks. No ticks by default.

`view/run` returns the value that you pass to `view/close`.

While you write a view, pass `:render` and `:step` as vars, `#'render` and `#'step`.
When you eval a new definition, the open view uses it at the next event.
An `:interval` gives that event without a key press.

## Events

`:step` gets each event as a vector that starts with a tag:

| Event | When |
|-------|------|
| `[tag]` | A key from `:bindings` was pressed. `tag` is the tag of that binding. |
| `[tag value]` | A [widget](#widgets) reported a change. You set the tag in the options of the widget. |
| `[:char "c"]` | A printable key with no binding was pressed, and no text [widget](#widgets) took it. |
| `[:paste text]` | Text was pasted, and no text [widget](#widgets) took it. |
| `[:tick ms]` | The time from `:interval` passed. `ms` is the current time in milliseconds. |
| `[:resize size]` | The terminal changed size. `size` is `{:rows n :cols n}`. |

`:bindings` cannot use the tags `:char`, `:paste`, `:tick`, and `:resize`.

## Layout

`render` returns a layout, a tree of nodes. Each node is a vector of a tag, a
map of options, and the content:

```clojure
[:vertical {}
 [:horizontal {}
  [:list {:state-path [:fruits] :percent 30 :border {:title "Fruits"}} fruits]
  [:viewport {:state-path [:detail] :border {:title "Detail"}} detail-rows]]
 [:help {:length 1}]]
```

* `[:vertical options & children]`: A container that draws its children from top to bottom.
* `[:horizontal options & children]`: A container that draws its children from left to right.

`:vertical` and `:horizontal` skip a `nil` child and splice in a sequence of
children.

`:list`, `:viewport`, and `:help` are described under [Widgets](#widgets).

### Size

A child with one of these options gets that size. The other children share the
space that is left equally. The number counts rows in a `:vertical` and columns
in a `:horizontal`.

| Option | The child gets |
|--------|----------------|
| `:length n` | Exactly `n`. |
| `:percent n` | `n` percent of the container. |

When the children do not fit, the last ones are cut off. To reach them, give
the container `:scroll true`. `TAB` then scrolls to each widget in order.

### Border

The `:border` option draws a box around a node. Its value is a map of these
keys, and `{}` draws a plain box. The box uses 2 rows and 2 columns of the size
of the node.

* `:title`: Text in the top line of the box.
* `:line`: `:single` (the default), `:rounded`, `:double`, or `:heavy`.
* `:style`, `:title-style`: The style of the line and of the title, as in a [segment](prompts.md#segments).

The box of a widget is faint while a different widget has the [focus](#focus).

### Text

`[:rows options rows]` draws rows of text, such as the "Picked" box in
[your first view](#your-first-view). Each row is a vector of [segments](prompts.md#segments), `{:text :style}` maps.

## Widgets

| Widget | Use |
|--------|-----|
| [`:list`](#list) | Select one item. |
| [`:table`](#table) | Select one item, shown in columns. |
| [`:tree`](#tree) | Open items to see their children. |
| [`:filter-list`](#filter-list) | Type to filter the items, then choose one. |
| [`:viewport`](#viewport) | Scroll rows of text. |
| [`:field`](#field) | Type one line of text. |
| [`:text-area`](#text-area) | Type many lines of text. |
| [`:select`](#select) | Choose one item from a dropdown. |
| [`:checkbox`](#checkbox) | Set true or false. |
| [`:button`](#button) | Send an event. |
| [`:tabs`](#tabs) | Select one title. |
| [`:help`](#help) | Show the keys of the view and of the focused widget. |

### Common options

These options work the same way in each widget:

* `:state-path`: A vector of keys, such as `[:fruits]`. The widget keeps its
  state at that path in the view state. The functions of the widget take that
  state as `widget-state`, such as `(list/selected-item (:fruits state) fruits)`.
* `:change-tag`, `:open-tag`, `:choose-tag`, `:press-tag`: To get an event from
  a widget, set one of these to a tag of your choice. With `:change-tag :fruit-selected`,
  a list sends `[:fruit-selected item]` to `step` each time its selected item changes.
  Each widget below lists the ones that it takes.
* `:style`: A map of a part of the widget to a style, such as
  `{:selected {:fg :green}}` for a list. Each widget below lists its parts. The
  `:focused` part applies while the widget has the focus.

### Focus

When a view opens, the first widget with a `:state-path` has the focus. `TAB`
and shift-`TAB` move it. To start on a different widget, give its `:state-path`
as `:focus` in `:init`: `{:focus [:port]}`.

A key in your `:bindings` does not go to the focused widget. If you bind `j`, a
list no longer moves down on `j`. A focused field, text area, or filter list
still takes each character that you type.

### list

```clojure
(def fruits [{:name "apple" :color :red}
             {:name "grape" :color :green}])

[:list {:state-path [:fruits] :text :name :change-tag :fruit-selected} fruits]
```

Options:

* `:text`: A function that turns an item into the text of its row.
* `:row`: Use in place of `:text` to style the row. A function that turns an
  item into a row of segments:
  `(fn [fruit] [{:text (:name fruit) :style {:fg (:color fruit)}}])` shows
  each name in its color.
* `:scrollbar`: `false` hides the scrollbar.
* `:change-tag`: Sends `[tag item]` when the selected item changes.

Functions:

* `(list/selected-item widget-state items)`: Returns the selected item.

Keys: `<up>` or `k`, `<down>` or `j`, `b` or `C-u` for a page up, `SPC` or `C-d`
for a page down, `<home>`, `<end>`, and `<` and `>` to scroll sideways.

Style parts: `:selected`, and `:track` and `:thumb` of the scrollbar.

### table

```clojure
(def people [{:name "Ada" :born 1815}
             {:name "Grace" :born 1906}])

[:table {:state-path [:people]
         :columns [{:title "Name" :text :name :length 10}
                   {:title "Born" :text :born}]}
 people]
```

Options:

* `:columns`: Required. A vector of one map for each column, with these keys:
  * `:title`: The text of the header.
  * `:text`: A function that turns an item into the text of its cell.
  * `:length`: The width of the column.
  * `:percent`: Use in place of `:length` to give the width as a percent of the table.
* `:scrollbar`: `false` hides the scrollbar.
* `:change-tag`: Sends `[tag item]` when the selected item changes.

Functions:

* `(table/selected-item widget-state items)`: Returns the selected item.

Keys: those of a list.

Style parts: those of a list, and `:header`.

### tree

```clojure
(def files [{:name "src" :children [{:name "core.clj"} {:name "util.clj"}]}
            {:name "deps.edn"}])

[:tree {:state-path [:files] :text :name :children :children :open-tag :opened} files]
```

With `src` open:

```text
▾ src
    core.clj
    util.clj
  deps.edn
```

Options:

* `:text`: A function that turns an item into the text of its row.
* `:children`: Required. A function that turns an item into its child items.
* `:open-tag`: Sends `[tag item]` when an item opens.
* `:change-tag`: Sends `[tag item]` when the selected item changes.

Functions:

* `(tree/selected-item widget-state options items)`: Returns the selected item.
  Put the `:children` function of the tree in `options`:
  `(tree/selected-item (:files state) {:children :children} files)`.

Keys: those of a list, `<right>` or `l` to open, `<left>` or `h` to close, and
`RET` to open or close.

Style parts: those of a list.

### filter-list

```clojure
[:filter-list {:state-path [:command] :prompt "> " :choose-tag :chosen} commands]
```

The list shows the items whose text has what you type as a substring. The
match is case-sensitive.

Options:

* `:text`: A function that turns an item into the text of its row.
* `:prompt`: Text before the text that you type. In the example, `> `.
* `:choose-tag`: Sends `[tag item]` when you press `RET`. In the example, `step` gets `[:chosen item]`.

Keys: `<up>`, `<down>`, `RET`, and those of a field.

Style parts: those of a list and of a field.

### viewport

```clojure
(def rows [[{:text "First line"}]
           [{:text "Second line" :style {:fg :green}}]])

[:viewport {:state-path [:doc] :wrap true} rows]
```

Options:

* `:wrap`: `true` wraps a long row at spaces. Without it, `<` and `>` scroll
  sideways.
* `:row`: A function that turns an item of the content into a row of segments.
* `:scrollbar`: `false` hides the scrollbar.

Keys: those of a list.

Style parts: `:track` and `:thumb` of the scrollbar.

### field

```clojure
[:field {:state-path [:port] :length 1 :prompt "Port: " :pattern #"\d{0,5}"}]
```

Options:

* `:prompt`: Text before the text that you type. In the example, `Port: `.
* `:pattern`: A regex that the text must match. In the example, the field
  takes 5 digits at most and ignores each other key.
* `:change-tag`: Sends `[tag text]` when the text changes.

Functions:

* `(field/text widget-state)`: Returns the text in the field.
* `(field/state text)`: Use in `:init` to open the view with text in the
  field: `{:port (field/state "7888")}`.

Keys: `<left>` or `C-b`, `<right>` or `C-f`, `<home>` or `C-a`, `<end>` or `C-e`,
`DEL` or `C-h`, `C-d` to delete forward, and `C-k` to delete to the end.

Style parts: `:prompt`, `:text`, `:cursor`.

### text-area

```clojure
[:text-area {:state-path [:notes] :border {:title "Notes"}}]
```

Options:

* `:change-tag`: Sends `[tag text]` when the text changes.

Functions:

* `(text-area/text widget-state)`: Returns the text in the text area.
* `(text-area/state text)`: Use in `:init` to open the view with text in the
  text area: `{:notes (text-area/state "First line")}`.

Keys: those of a field, `RET` for a new line, `<up>` or `C-p`, and `<down>` or `C-n`.

Style parts: `:text`, `:cursor`.

### select

```clojure
[:select {:state-path [:region] :length 1 :prompt "Region: "} ["us-east-1" "eu-west-1"]]
```

Options:

* `:prompt`: Text before the chosen item. In the example, `Region: `.
* `:placeholder`: Text to show while no item is chosen. `"--select--"` by default.
* `:text`: A function that turns an item into the text that the select shows.
* `:change-tag`: Sends `[tag item]` when the chosen item changes.

Functions:

* `(select/value widget-state)`: Returns the chosen item, or `nil` when no item
  is chosen.
* `(select/state item)`: Use in `:init` to open the view with an item chosen:
  `{:region (select/state "eu-west-1")}`.

Keys: `RET` or `SPC` opens the dropdown. In the dropdown, the keys of a list
move the selection, `RET` chooses, and `ESC` closes it.

Style parts: `:prompt`, `:text`, `:placeholder`, `:focused`, and those of a list for the dropdown.

### checkbox

```clojure
[:checkbox {:state-path [:create?] :length 1 :change-tag :create-changed} "Create the database"]
```

`(:create? state)` is `true` when the box is checked.

Options:

* `:prompt`: Text before the box.
* `:change-tag`: Sends `[tag value]` when the value changes.

Keys: `SPC`.

Style parts: `:prompt`, `:text`, `:focused`.

### button

```clojure
[:button {:state-path [:ok] :length 1 :press-tag :ok-pressed} "OK"]
```

A button keeps no state. It needs the `:state-path` only to take the focus.

Options:

* `:press-tag`: Sends `[tag nil]` when you press the button. In the example, `step` gets `[:ok-pressed nil]`.
* `:prompt`: Text before the button.

Keys: `RET` or `SPC`.

Style parts: `:prompt`, `:text`, `:focused`.

### tabs

```clojure
[:tabs {:state-path [:tab] :length 1 :change-tag :tab-changed} ["Vars" "Keys"]]
```

Options:

* `:change-tag`: Sends `[tag title]` when the selected title changes. In the
  example, `<right>` sends `[:tab-changed "Keys"]`.

Functions:

* `(tabs/selected-title widget-state titles)`: Returns the selected title.

Keys: `<left>` or `h`, and `<right>` or `l`.

Style parts: `:text`, `:selected`, `:focused`.

### help

```clojure
[:help {:length 1}]
```

Shows the keys of the view and of the focused widget. `?` shows the same keys in any view.

Style parts: `:key`, `:description`.

## Dialogs

`(view/dialog text options)` shows a dialog above the view. Call it in `step`:

```clojure
(defn step [state [tag]]
  (case tag
    :quit (let [answer (view/dialog "Discard the form?" {:buttons ["Discard" "Keep"]})]
            (if (= answer "Discard") (view/close nil) state))
    state))
```

It returns the label of the pressed button, or `nil` after `ESC`.

Options:

* `:title`: The title of the dialog.
* `:buttons`: A vector of labels. `["OK"]` by default.

## Running a view from a command

To open a view without an editor, make it a [command](keys.md#your-own-commands).
The `:keybindings` button in the [config editor](configuration.md#config-editor) creates `src/dev/keybindings.clj`
in your config directory. Save `dev.fruit` next to it as `fruit.clj`, and add the command to `install`:

```clojure
(ns dev.keybindings
  (:require
    [clojure-cli.repl.api.input :as input]
    [dev.fruit :as fruit]))

(defn install [reader]
  (input/add-command reader "fruits" fruit/show))
```

The command browser on `C-x p` then lists `fruits`.
