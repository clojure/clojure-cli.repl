# Keys and commands

Each action of the REPL, such as `inspect` or `config-editor`, is a command.
Commands can be run from the command browser or with a key. You can add your
own commands and change the keys.

## Command browser

Press `C-x p` to see every command and its key. Type to filter the list, then
press `RET` to run the selected command or `ESC` to close.

## Built-in commands

| Command | Default key | Effect |
|---------|-------------|--------|
| `command-browser` | `C-x p` | Open the command browser. |
| `config-editor` | none | Open the [config editor](configuration.md). |
| `reload-config` | none | Apply changes made to a config file. |
| `eval-form-at-cursor` | none | Eval the form at the cursor and print the result above the prompt. |
| `doc-at-cursor` | none | Show the doc for the symbol at the cursor, Clojure or Java. |
| `inspect` | none | Open the [inspector](inspector.md) on the last result. |
| `paredit/<op>` | one for each op | [Structural editing](editing.md). |

To change the key for a command, open the config editor and type a
[key string](#key-strings) on the Keys tab. You can also set it in a config file,
where the config key is the command name as a keyword:

```clojure
;; .cljconf/org.clojure/clojure-cli.repl.edn
{:inspect "C-x i"}
```

## Your own commands

The easiest way to add a command is from the config editor. On the Keys tab,
press the button next to `:keybindings`. This creates a function with an example
command and opens it in your editor:

```clojure
(ns dev.keybindings
  (:require
    [clojure-cli.repl.api.input :as input]))

(defn install [reader]
  ;; Example: a command that inserts a UUID at the cursor, on C-t
  (input/add-command reader "insert-uuid"
                     (fn [] (.write (.getBuffer reader) (str (random-uuid))))
                     {:key "C-t"}))
```

Each call to `input/add-command` takes the reader, a name for the command, and a
zero-arg function to run. Two options are available:

* `:key`: a [key string](#key-strings) that runs the command.
* `:confirm`: when true, the command browser asks before running the command.

A command can print, eval code on the server, and open a [view](view.md) with [the api](api.md).

When you close your editor the REPL reloads the function, so new commands are
available immediately and commands you deleted are removed.

The config editor also sets the `:keybindings` config key, which tells the REPL
to call your function when it starts:

```clojure
;; .cljconf/org.clojure/clojure-cli.repl.edn
{:keybindings dev.keybindings/install}
```

## Key strings

Key strings use Emacs key notation.

| Key string | Keys |
|------------|------|
| `x` | x |
| `C-e` | ctrl-e |
| `M-r` | alt-r |
| `C-M-f` | ctrl-alt-f |
| `C-x d` | ctrl-x, then d |
| `TAB` `RET` `SPC` `ESC` `DEL` | named keys |
| `<up>` `<down>` `<left>` `<right>` `<home>` `<end>` `<backtab>` | special keys |

* `<backtab>` is shift-tab.
* `C-` and `M-` cannot be used with special keys.
* `C-c` interrupts and cannot be bound.
* An invalid key string in a config file stops the client with an error.

**NOTE** `M-` keys on macOS only work when your terminal sends Option as Meta.
