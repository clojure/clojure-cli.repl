# The api

Your own [commands](keys.md#your-own-commands), [prompts](prompts.md), and
[views](view.md) run in the client and use these namespaces:

```clojure
(ns dev.keybindings
  (:require
    [clojure-cli.repl.api.input :as input]
    [clojure-cli.repl.api.output :as output]
    [clojure-cli.repl.api.session :as session]))
```

## Input: `clojure-cli.repl.api.input`

* `(input/add-command reader command-name f options)`: Add the zero-arg function `f`
  as a [command](keys.md#your-own-commands). `options` is optional.
* `(input/bind-key reader keyseq widget)`: Bind a JLine widget to a keyseq without
  adding a command. Prefer `add-command`, which also lists the command in the
  command browser.
* `(input/key-sequence key-string)`: Given a [key string](keys.md#key-strings) `key-string`, return
  the keyseq, the characters the terminal sends for those keys.
* `(input/widget f)`: Given a zero-arg function `f`, return a JLine widget that
  runs it. Any return value of `f` is ignored.

## Output: `clojure-cli.repl.api.output`

* `(output/print-above segments)`: Given display [`segments`](prompts.md#segments), print them above the
  input line without disturbing in-progress input.
* `(output/show-below segments)`: Given display [`segments`](prompts.md#segments), show them in a pane
  pinned under the input line. Nil segments clear the pane.
* `(output/page title text)`: Given a `title` and `text`, display them full screen.
* `(output/width)`, `(output/height)`: Returns the current terminal size.
* `output/reader`, `(output/terminal)`: The LineReader (an atom) and the Terminal.
  For anything JLine offers that no helper provides access to, e.g.,
  the cursor shape, built in widgets, buffer styling.

## Session: `clojure-cli.repl.api.session`

* `(session/eval-code code)`: Eval the `code` string on the server in the
  current namespace and return the merged response map (`:value`, `:out`,
  `:err`, `:ex`). A command can use it to run project code on the server.
* `session/session`: An atom holding the nREPL session.
* `session/current-ns`, `session/last-response`: Atoms holding the current namespace and last
   eval response for use in [prompts](prompts.md#repl-state).

## View: `clojure-cli.repl.api.view`

Full screen views and dialogs. See [Views](view.md).
