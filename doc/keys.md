# Keys

`:keybindings` names one function that binds any number of
[key strings](configuration.md#key-strings). Each bound key runs a zero-arg function.

Example: Insert a UUID at the cursor with `C-t`

```clojure
;; .cljconf/org.clojure/clojure-cli.repl.edn
{:keybindings dev.keybindings/install}
```

```clojure
(ns dev.keybindings
  (:require [clojure-cli.repl.api.input :as input]))

(defn install [reader]
  (input/bind-key reader (input/key-sequence "C-t")
                  (input/widget
                    (fn [] (.write (.getBuffer reader) (str (random-uuid)))))))
```

## The api

### Input: `clojure-cli.repl.api.input`

* `(input/key-sequence key-string)`: Given a [key string](configuration.md#key-strings) `key-string`, return the characters the terminal sends for the corresponding keys.
* `(input/widget f)`: Given a zero-arg function `f`, return a JLine widget that
  runs it. Any return value of `f` is ignored.
* `(input/bind-key reader keyseq widget)`: Bind the widget to the keyseq.

### Output: `clojure-cli.repl.api.output`

* `(output/print-above segments)`: Given display [`segments`](prompts.md#segments), print them above the
  input line without disturbing in-progress input.
* `(output/show-below segments)`: Given display [`segments`](prompts.md#segments), show them in a pane
  pinned under the input line. Nil segments clear the pane.
* `(output/page title text)`: Given a `title` and `text`, display them full screen.
* `(output/width)`, `(output/height)`: Returns the current terminal size.
* `output/reader`, `(output/terminal)`: The LineReader (an atom) and the Terminal.
  For anything JLine offers that no helper provides access to, e.g.,
  the cursor shape, built in widgets, buffer styling.

### Session: `clojure-cli.repl.api.session`

* `(session/eval-code code)`: Eval the `code` string on the server in the
  current namespace and return the merged response map (`:value`, `:out`,
  `:err`, `:ex`). This enables a binding in the client to run project code on
  the server.
* `session/session`: An atom holding the nREPL session.
* `session/current-ns`, `session/last-response`: Atoms holding the current namespace and last
   eval response for use in [prompts](prompts.md#repl-state).
