# clojure-cli.repl

An extensible terminal REPL for the Clojure CLI with multi-line editing, completion,
structural editing, doc lookup, and a data inspector. It can be used independently
or with your editor, where each evaluation shows in the terminal. You can write
Clojure functions to customize the prompt, key bindings, and eval, print, and error hooks.

A command browser enables discovery and lists each command and its key binding.
The built-in config editor allows you to change settings without restarting the REPL.

It also provides a TUI API. The inspector, the command browser, and
the config editor are built with it. Use the same lists, tables, trees, and
forms to build full-screen tools for your own project.

## Try it

Run this in any project directory:

```
clojure -Sdeps '{:deps {io.github.clojure/clojure-cli.repl-server {:mvn/version "0.2.3"}}}' -M -m clojure-cli.repl.server repl
```

Press `C-x p` (ctrl-x, then p) to open the command browser.

## Install

To use the REPL in all projects, add this alias to the `deps.edn` in your Clojure
config directory. That is `~/.clojure` unless `CLJ_CONFIG` or `XDG_CONFIG_HOME` is set.

```clojure
{:aliases
 {:repl {:extra-deps {io.github.clojure/clojure-cli.repl-server {:mvn/version "0.2.3"}}
         :main-opts ["-m" "clojure-cli.repl.server" "repl"]}}}
```

Then run `clojure -M:repl` in a project directory.

**Note: Java 17+ and Clojure 1.10+ are required. Java doc lookup needs Clojure 1.11+.
On Windows, use [WSL](https://clojure.org/guides/install_clojure#_windows_instructions).**

## Features

| Feature | Run it with | Docs |
|---------|-------------|------|
| Command browser | `C-x p` | [Keys and commands](doc/keys.md) |
| Config editor | `config-editor` command | [Configuration](doc/configuration.md) |
| Completion | `TAB` | [Completion](doc/configuration.md#completion) |
| Structural editing | `C-x` chords, such as `C-x )` | [Structural editing](doc/editing.md) |
| Eval the form at the cursor | `eval-form-at-cursor` command | [Keys and commands](doc/keys.md#built-in-commands) |
| Doc for the symbol at the cursor | `doc-at-cursor` command | [Keys and commands](doc/keys.md#built-in-commands) |
| Browse the last result | `inspect` command | [Inspector](doc/inspector.md) |
| Custom prompt | Config editor | [Prompts](doc/prompts.md) |
| Custom keys and commands | Config editor | [Keys and commands](doc/keys.md#your-own-commands) |
| Api for your own commands and prompts | `clojure-cli.repl.api` namespaces | [The api](doc/api.md) |
| Full screen views | `clojure-cli.repl.api.view` | [Views](doc/view.md) |
| Eval, print, and error hooks | Config editor | [Hooks](doc/hooks.md) |
| Server data on eval responses | Config editor | [Middleware](doc/middleware.md) |
| Editor evaluations in the terminal | An nREPL editor | [Editors](doc/editors.md) |

To give a command a key, use the Keys tab of the config editor.

## Development

The REPL runs as two processes. An nREPL server on the project classpath evaluates
code. A JLine client in its own JVM provides the terminal prompt, which keeps the
client dependencies off the project classpath.

From the repo root, `clojure -M:repl` runs the server and the client from source.
Run the tests from the `client` directory:

```
clojure -M:test
```

## Copyright and License

Copyright © 2026

All rights reserved. The use and
distribution terms for this software are covered by the
[Eclipse Public License 1.0] which can be found in the file
LICENSE at the root of this distribution. By using this software
in any fashion, you are agreeing to be bound by the terms of this
license. You must not remove this notice, or any other, from this
software.

[Eclipse Public License 1.0]: https://opensource.org/license/epl-1-0
