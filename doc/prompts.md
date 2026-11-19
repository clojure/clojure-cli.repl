# Prompts

The default prompt is the current namespace followed by ` => `. You can replace it
with your own, which can use color, span several lines, and show data from the
client and the server.

## Your own prompt

The easiest way to start is from the config editor. On the REPL tab, press the
button next to `:prompt`. This creates a full-width prompt and opens it in your
editor:

![Two-line full-width prompt with labeled segments](images/prompt.png)

The new prompt takes effect when you close your editor, without a restart.

The time of the last eval and the server heap come from
[middleware](middleware.md). The config editor creates this middleware with
the prompt when the `:middleware` config key is empty.

The config editor also sets the `:prompt` config key, which tells the REPL
which function to call:

```clojure
;; .cljconf/org.clojure/clojure-cli.repl.edn
{:prompt dev.prompt/prompt}
```

The function takes no arguments and returns the prompt as a vector of
[segments](#segments). The REPL calls it before each input line. For a simpler
prompt, replace the contents of the file:

```clojure
(ns dev.prompt
  (:require
    [clojure-cli.repl.api.session :as session]))

(defn prompt []
  [{:text @session/current-ns :style {:fg :blue :bold true}}
   {:text " => "}])
```

## Segments

Each segment is a map with `:text` and an optional `:style`:

```clojure
{:text "user" :style {:fg :blue :bold true}}
```

Style keys: `:fg`, `:bg`, `:bold`, `:faint`, `:italic`, `:underline`, and `:inverse`.
Colors: `:black`, `:red`, `:green`, `:yellow`, `:blue`, `:magenta`, `:cyan`, `:white`,
and their `:bright-*` variants or an xterm 256 value (0-255).

A `{:text "\n"}` segment starts a new line and can be used to create multi-line prompts.

## REPL state

A prompt can read this client state:

* `clojure-cli.repl.api.session/current-ns`: An atom holding the name of the current namespace
* `clojure-cli.repl.api.session/last-response`: An atom holding the last eval's nREPL response. An `:ex` key is present if the eval threw an error.
* `(clojure-cli.repl.api.output/width)`: The current terminal column width.

See [the api](api.md) for the other functions.

## Server data

To isolate dependencies, the prompt runs in a separate process from where code is evaluated.
[Middleware](middleware.md#adding-data-to-responses) is required to add server data to the prompt.
