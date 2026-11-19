# Operations

The clojure-cli.repl client works with an nREPL server on any runtime. This page
is for the author of such a server. It documents the operations that the client
sends in addition to the standard nREPL operations `clone`, `eval`, `interrupt`,
and `completions`, which the [nREPL operations reference](https://nrepl.org/nrepl/ops.html) documents.

As in nREPL, each reply has the `:id` and the `:session` of its request, and the
last reply has the status `done`. The examples omit `:id` and `:session`.

## doc

Return the documentation for a symbol. The client shows the text as it is.

Request:

| Key | Value |
|-----|-------|
| `:op` | `"doc"` |
| `:sym` | the symbol, with or without a namespace or an alias |
| `:ns` | the namespace to resolve `:sym` in |

Reply:

| Key | Value |
|-----|-------|
| `:doc` | the documentation text, or a message when the symbol has none |

```clojure
;; request
{:op "doc" :sym "map" :ns "user"}
;; reply
{:doc "clojure.core/map\n..." :status ["done"]}
```

## auto-require

Require libspecs in a namespace. The client sends it on startup and each time
its current namespace changes.

Request:

| Key | Value |
|-----|-------|
| `:op` | `"auto-require"` |
| `:libspecs` | a vector of libspecs, as an EDN string |
| `:ns` | the namespace to require them in |

Reply:

| Key | Value |
|-----|-------|
| `:error` | the message of the first libspec that fails to load, absent when all load |

```clojure
;; request
{:op "auto-require" :libspecs "[[clojure.string :as s]]" :ns "user"}
;; reply
{:status ["done"]}
```

## hooks

Install the [hooks](hooks.md) that the request names. A hook that the request
does not name returns to its default, so `{}` removes all hooks. The hooks apply
to each eval on the server, from the client and from an editor. The client sends
it after a config change.

Request:

| Key | Value |
|-----|-------|
| `:op` | `"hooks"` |
| `:values` | a map of `:eval-hook`, `:print-hook`, and `:caught-hook` to the qualified symbol of a hook function, as an EDN string |

Reply:

| Key | Value |
|-----|-------|
| `:error` | the failure message, absent when all hooks load; after a failure, no hook changes |

```clojure
;; request
{:op "hooks" :values "{:print-hook dev.hooks/print-hook}"}
;; reply
{:status ["done"]}
```

## dynamic-vars

Set dynamic vars in the session of the request, and read their current values.
The client sends it after a config change, and sends `{}` to read the values.

The request can set the vars of these keys: `:warn-on-reflection`, `:print-meta`,
`:print-length`, `:print-level`, `:print-namespace-maps`, `:unchecked-math`,
`:assert`, and `:compile-path`. Each key sets the var of the same name:
`:print-length` sets `*print-length*`. A var that the request does not name
keeps its value.

Request:

| Key | Value |
|-----|-------|
| `:op` | `"dynamic-vars"` |
| `:values` | a map of keys to the values to set, as an EDN string; the server ignores any other key |

Reply:

| Key | Value |
|-----|-------|
| `:values` | a map of each key to the current value of its var, as an EDN string |

```clojure
;; request
{:op "dynamic-vars" :values "{:print-length 20}"}
;; reply
{:values "{:warn-on-reflection false, :print-meta false, :print-length 20, :print-level nil, :print-namespace-maps true, :unchecked-math false, :assert true, :compile-path \"classes\"}"
 :status ["done"]}
```

## inspect

The server holds the state of one inspector. Each operation changes that state,
and each reply is the [view](#reply) that the client draws.

### inspect-start

Start the inspector on `*1` of the session with the most recent evaluation sent from an editor or a [watching](#watch) client.

Request:

| Key | Value |
|-----|-------|
| `:op` | `"inspect-start"` |
| `:rows` | the number of entries in a page |
| `:cols` | the terminal width |

### inspect-in

Enter the entry at `:idx`.

Request:

| Key | Value |
|-----|-------|
| `:op` | `"inspect-in"` |
| `:idx` | the index of an entry in the collection, from 0 |

### inspect-out

Return to the enclosing value.

Request:

| Key | Value |
|-----|-------|
| `:op` | `"inspect-out"` |

### inspect-page

Move the page by `:delta`.

Request:

| Key | Value |
|-----|-------|
| `:op` | `"inspect-page"` |
| `:delta` | the number of pages to move, negative for backward; the server stops at the first and the last page |

### inspect-toggle-meta

Show or hide the metadata of the current value.

Request:

| Key | Value |
|-----|-------|
| `:op` | `"inspect-toggle-meta"` |
| `:cursor` | the selected row of the page, which the reply returns when the metadata hides |

### inspect-toggle-table

Switch between a list and a table.

Request:

| Key | Value |
|-----|-------|
| `:op` | `"inspect-toggle-table"` |

### inspect-def

Define the current value as a var named `:name` in the namespace of the session with the most recent evaluation sent from an editor or a watching client.

Request:

| Key | Value |
|-----|-------|
| `:op` | `"inspect-def"` |
| `:name` | a var name |

### Reply

The reply of each inspect operation has `:view`, a map as an EDN string. The
client draws the text of the view as it is, so the server formats each entry to
fit `:cols`. A view is a collection or a leaf.

Every view has these keys:

| Key | Value |
|-----|-------|
| `:path` | the path to the current value |
| `:info` | the type, with the item count for a collection |
| `:header` | the table column header, or `""` |
| `:meta-action` | what `inspect-toggle-meta` does next: `"meta"` to show the metadata, `"hide"` to hide it, or `nil` when the value has none |

A collection adds its entries:

| Key | Value |
|-----|-------|
| `:start` | the index of the first entry shown |
| `:total` | the number of entries |
| `:entries` | the entries shown, each a string |
| `:alt-view` | what `inspect-toggle-table` changes to: `"list"`, `"table"`, or `nil` when the value is not a table |

A leaf adds the value:

| Key | Value |
|-----|-------|
| `:leaf` | the value as a string |

Some operations add a key:

| Key | Added by | Value |
|-----|----------|-------|
| `:cursor` | `inspect-out`, `inspect-toggle-meta` | the row of the page to select |
| `:defd` | `inspect-def` | the printed var it created |
| `:note` | any operation | a message, usually an error |

```clojure
;; request
{:op "inspect-start" :rows 40 :cols 80}
;; reply :view after parsing the edn
{:path "*1"
 :info "PersistentArrayMap · 3 items"
 :header ""
 :meta-action nil
 :start 0
 :total 3
 :entries [":a · 1"
           ":items · [{:id 1, :qty 4} {:id 2, :qty 8}]"
           ":note · \"hello inspector\""]
 :alt-view nil}
```

## watch

Receive the evals that an editor sends to the server. The request has no `done`
reply. The server sends replies for as long as the connection is open.

Request:

| Key | Value |
|-----|-------|
| `:op` | `"watch"` |

The server reports each `load-file` request, and each `eval` request that has a
`:file` key. An editor sends `:file` with an eval, and the client does not.
Every reply has `:eval-id`, the `:id` of the request from the editor.

The first reply of an eval is its code:

| Key | Value |
|-----|-------|
| `:code` | the code, or `(load-file "<path>")` for a `load-file` request, with its `:file-path` |
| `:ns` | the namespace of the eval, when the editor sent one |
| `:column` | the column of the code in its file, when the editor sent one |

The next replies are the responses that the editor gets for the eval, without
the `:id`, `:session`, and `:status` of the editor. The reply for the `done`
response has the status `eval-done`.

```clojure
;; request
{:op "watch"}
;; replies for one eval from an editor
{:eval-id "e1" :code "(+ 1 2)" :ns "user" :column 1}
{:eval-id "e1" :value "3" :ns "user"}
{:eval-id "e1" :status ["eval-done"]}
```

## middleware

Install the nREPL [middleware](middleware.md) that the `:middleware` config key
names, in place of the middleware from the last install. The request has no
values, because the server reads the key from its [config files](configuration.md#config-files).
The client sends it after a change to `:middleware` or to the code of a
middleware. A server that cannot load nREPL middleware replies `done`.

Request:

| Key | Value |
|-----|-------|
| `:op` | `"middleware"` |

Reply:

| Key | Value |
|-----|-------|
| `:error` | the failure message, absent when all middleware load; after a failure, the middleware from the last install stays |

```clojure
;; request
{:op "middleware"}
;; reply
{:status ["done"]}
```
