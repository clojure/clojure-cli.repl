# Structural editing

Structural editing operates on whole forms. You can pull a form into another,
push a form out, wrap, split, raise, and the brackets will be kept balanced for you.
Each op is a command with a default key. The [command browser](keys.md#command-browser) lists them.

| Op | Default key | Effect |
|----|-------------|--------|
| `:paredit/slurp-forward` | `C-x )` | Pull the next form into the enclosing form. |
| `:paredit/slurp-forward-fully` | `C-x >` | Pull all following forms into the enclosing form. |
| `:paredit/slurp-backward` | `C-x (` | Pull the previous form into the enclosing form. |
| `:paredit/slurp-backward-fully` | `C-x <` | Pull all preceding forms into the enclosing form. |
| `:paredit/barf-forward` | `C-x }` | Push the last form out of the enclosing form. |
| `:paredit/barf-backward` | `C-x {` | Push the first form out of the enclosing form. |
| `:paredit/splice` | `C-x s` | Remove the brackets of the form at the cursor. |
| `:paredit/splice-killing-forward` | `C-x f` | Splice the enclosing form, deleting the form at the cursor and everything after it. |
| `:paredit/splice-killing-backward` | `C-x b` | Splice the enclosing form, deleting everything before the cursor. |
| `:paredit/raise` | `C-x r` | Replace the enclosing form with the form at the cursor. |
| `:paredit/kill` | `C-k` | Delete the form at the cursor and everything after it in the enclosing form. |
| `:paredit/split` | `C-x S` | Split the enclosing form at the cursor. |
| `:paredit/join` | `C-x J` | Join the forms left and right of the cursor. |
| `:paredit/move-to-prev` | `C-x P` | Move the form at the cursor to its previous depth-first position. |
| `:paredit/wrap-list` | `C-x w` | Wrap the form at the cursor in `()`. |
| `:paredit/wrap-vector` | `C-x [` | Wrap the form at the cursor in `[]`. |
| `:paredit/wrap-map` | `C-x m` | Wrap the form at the cursor in `{}`. |
| `:paredit/wrap-set` | `C-x #` | Wrap the form at the cursor in `#{}`. |

## Changing a key

Open the [config editor](configuration.md#config-editor) and type a [key string](keys.md#key-strings) for the op
on the Keys tab. You can also set it in a config file:

```clojure
;; .cljconf/org.clojure/clojure-cli.repl.edn
{:paredit/raise "C-x R"}
```

## Bracket pairs

Set `:bracket-pairs` to `true` to insert the closing bracket when you type `(`, `[`, or `{`.
`RET` then evals only when the cursor is at the end of the input. Anywhere else it starts a new line.

```clojure
;; .cljconf/org.clojure/clojure-cli.repl.edn
{:bracket-pairs true}
```
