# Configuration

Most settings can be changed in the config editor while the REPL is running.
The settings are saved in EDN files, which you can also edit by hand.

## Config editor

Open the [command browser](keys.md#command-browser) with `C-x p` and run `config-editor`.
The editor has tabs for dynamic vars, REPL and input settings, keys, and hooks.

Press `ESC` when you are done. If you made changes, the editor asks whether to
save them to the project or to the user config file. Saved changes take effect
immediately, without a restart.

## Config files

The config editor saves to one of two files:

* project: `.cljconf/org.clojure/clojure-cli.repl.edn` in the project dir
* user: `.cljconf/org.clojure/clojure-cli.repl.edn` in your
  [Clojure config directory](../README.md#install), usually `~/.clojure`

Each file is a flat map of keyword keys. A key in the project file overrides
the same key in the user file.

```clojure
;; .cljconf/org.clojure/clojure-cli.repl.edn
{:prompt dev.prompt/prompt
 :history :project
 :warn-on-reflection true}
```

After you edit a file by hand, run the `reload-config` command to apply the change.

## Config keys

The scope column names the process a key configures. Either the JLine client or the nREPL server.

| Key | Scope | Value | Effect | Default |
|-----|-------|-------|--------|---------|
| `:prompt` | client | [qualified symbol](#user-code) | Replaces the [prompt](prompts.md). | `ns => ` |
| `:editing-mode` | client | `:vi` or `:emacs` | Editing keybindings. | `:emacs` |
| `:history` | client | `:project` or `:user` | [Where input history persists](#history). | `:user` |
| `:bracket-pairs` | client | boolean | Auto close `[({` characters. | `false` |
| `:keybindings` | client | [qualified symbol](#user-code) | [Adds your own commands](keys.md#your-own-commands). | none |
| `:auto-require` | client | vector of libspecs | [Required into each namespace](#auto-require). | none |
| `:follow-editor-ns` | client | boolean | Enter the namespace of each eval [sent from an editor](editors.md). | `false` |
| `:echo-editor-code` | client | boolean | Show the code of each eval [sent from an editor](editors.md) above its output. | `true` |
| `:client-port` | client | int | nREPL port of the client, for [writing a view](view.md#your-first-view) from an editor. | none |
| `:middleware` | server | vector of [qualified symbols](#user-code) | [Server data on eval responses](middleware.md). | none |
| `:eval-hook` | server | [qualified symbol](#user-code) | [Wraps eval](hooks.md). | none |
| `:print-hook` | server | [qualified symbol](#user-code) | [Wraps result printing](hooks.md). | none |
| `:caught-hook` | server | [qualified symbol](#user-code) | [Wraps error reporting](hooks.md). | none |
| `:init` | server | [qualified symbol](#user-code) | [Runs once at startup](#init). | none |
| `:port` | server | int | nREPL port. | a free port |
| `:print-length` | server | int | `*print-length*` | `nil` |
| `:print-level` | server | int | `*print-level*` | `nil` |
| `:print-meta` | server | boolean | `*print-meta*` | `false` |
| `:print-namespace-maps` | server | boolean | `*print-namespace-maps*` | `true` |
| `:warn-on-reflection` | server | boolean | `*warn-on-reflection*` | `false` |
| `:unchecked-math` | server | boolean or `:warn-on-boxed` | `*unchecked-math*` | `false` |
| `:assert` | server | boolean | `*assert*` | `true` |
| `:compile-path` | server | string | `*compile-path*` | `"classes"` |

To set the key for a [built-in command](keys.md#built-in-commands), use the command
name as the config key, such as `:inspect "C-x i"`.

`:init`, `:port`, and `:client-port` are set only in a config file. They are read
at startup, so a change to them needs a restart.

## History

`:history` specifies whether a `history` file is saved in each `:project`
or in a single global file for the `:user`. Search with `C-r` and
navigate with up/down arrows.

## Auto require

`:auto-require` takes a vector of libspecs:

```clojure
;; .cljconf/org.clojure/clojure-cli.repl.edn
{:auto-require [[clojure.string :as s]
                [clojure.repl :refer [doc source dir]]]}
```

The aliases and refers defined here will always be available. The REPL requires them
in the starting namespace and again in each namespace it enters. Libspecs resolve on
the server classpath, which includes the config's [user code](#user-code) and [dependencies](#dependencies).

## Completion

TAB completes vars, namespaces, keywords, and Java classes and methods. To also
complete local bindings, add compliment to the server:

```clojure
;; .cljconf/org.clojure/clojure-cli.repl/deps.edn
{:paths ["src"]
 :aliases {:clojure-cli.repl/server {:extra-deps {compliment/compliment {:mvn/version "0.8.2"}}}}}
```

## Init

`:init` names a function of no arguments. The server calls it once at startup,
before clients connect. If the function throws, the server prints the error and
continues to start.

```clojure
;; .cljconf/org.clojure/clojure-cli.repl.edn
{:init dev.uptime/install}
```

This example defines a `user/uptime` function that returns the milliseconds
since the server started.

```clojure
(ns dev.uptime
  (:import [java.lang.management ManagementFactory]))

(defn install []
  (intern 'user 'uptime (fn [] (.getUptime (ManagementFactory/getRuntimeMXBean)))))
```

## User code

Some configuration keys take a qualified symbol naming a function provided by the user.
That code should live in the `clojure-cli.repl/src` dir next to the config file.
For example `dev.prompt/prompt` maps to `.cljconf/org.clojure/clojure-cli.repl/src/dev/prompt.clj`.
For the prompt, your own commands, the hooks, and middleware, the config editor creates this file for you.
It loads the file each time you close your editor. `reload-config` does not load code files.

## Dependencies

You can place a `deps.edn` in the `clojure-cli.repl` dir next to the config file to put user code
and libraries on the classpath. Entries in `:deps` load in both processes.
The aliases `:clojure-cli.repl/client` and `:clojure-cli.repl/server`
are used to target one process.

```clojure
;; .cljconf/org.clojure/clojure-cli.repl/deps.edn
{:paths ["src"]
 :deps  {org.clojure/data.json {:mvn/version "2.5.2"}}
 :aliases {:clojure-cli.repl/client {:extra-deps {...}}
           :clojure-cli.repl/server {:extra-deps {compliment/compliment {:mvn/version "0.8.2"}}}}}
```
