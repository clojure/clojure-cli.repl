# Editors

When an editor connects to the REPL server with nREPL, the terminal REPL shows
each evaluation that the editor sends, with the prompt, the namespace that the
code ran in, the code, and the output.

![editor evaluation gif](images/editor.gif)

Connecting this way brings any existing editor workflow closer to the REPL and
lets you use the [inspector](inspector.md) in the terminal to open results
of editor evaluations. [Hooks](hooks.md) and [middleware](middleware.md) from your configuration apply
to editor evaluations, and with [`:follow-editor-ns`](#namespace) the terminal enters
the namespace of each editor evaluation and requires your [`:auto-require`](configuration.md#auto-require) libspecs into it.

## Connecting

Start the REPL with `clojure -M:repl`. Editors connect through the `.nrepl-port`
file that it writes.

* Conjure: connects when you open a Clojure file.
* Calva: run "Calva: Connect to a Running REPL Server in your Project".
* CIDER: run `cider-connect`.

## Starting the server from your editor

Your editor can start the server, and the terminal REPL can attach to it later.
Add these two aliases next to `:repl`, with the same version in both:

```clojure
;; ~/.clojure/deps.edn
{:aliases
 {:serve {:extra-deps {io.github.clojure/clojure-cli.repl-server {:mvn/version "0.2.3"}}
          :main-opts ["-m" "clojure-cli.repl.server"]}
  :attach {:replace-paths []
           :replace-deps {io.github.clojure/clojure-cli.repl-client {:mvn/version "0.2.3"}}
           :jvm-opts ["--enable-native-access=ALL-UNNAMED"]
           :main-opts ["-m" "clojure-cli.repl.client"]}}}
```

Then make `clojure -M:serve` the command that your editor runs:

* Conjure: set `vim.g["conjure#client#clojure#nrepl#connection#auto_repl#cmd"]` to `"clojure -M:serve"`.
* Calva: add a custom connect sequence with
  `"customJackInCommandLine": "clojure -M:serve"` and `"nReplPortFile": [".nrepl-port"]`.
* CIDER: set `cider-jack-in-cmd` to `"clojure -M:serve"`.

Run `clojure -M:attach` in the project directory to start the terminal REPL, by
hand or scripted from your editor.

## Code echo

Set `:echo-editor-code` to `false` to show only the output of each editor evaluation.

```clojure
;; .cljconf/org.clojure/clojure-cli.repl.edn
{:echo-editor-code false}
```

## Namespace

Each editor evaluation runs in the namespace of the file that the code comes
from. By default, the terminal namespace does not change. Set
`:follow-editor-ns` to `true` to make the terminal enter the namespace of each editor evaluation.

```clojure
;; .cljconf/org.clojure/clojure-cli.repl.edn
{:follow-editor-ns true}
```

## cider-nrepl

Calva and CIDER use cider-nrepl for some features, such as the debugger and the
test runner. To use them, add cider-nrepl to the server. See [third-party middleware](middleware.md#third-party-middleware).
