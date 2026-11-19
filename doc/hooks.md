# Hooks

Hooks can change how the server evals code, prints results, and reports errors.

## Your own hooks

The easiest way to start is from the [config editor](configuration.md#config-editor). The Hooks tab has a button
for each hook: `:eval-hook`, `:print-hook`, and `:caught-hook`. Press one to
create this file and open it in your editor:

```clojure
(ns dev.hooks)

(defn eval-hook [default-eval]
  (fn [form]
    (default-eval form)))

(defn print-hook [default-print]
  (fn [value writer _options]
    (default-print value writer)))

(defn caught-hook [default-caught]
  (fn [throwable]
    (default-caught throwable)))
```

Each hook function is given the default function and returns a new one:

* `eval-hook`: Given `clojure.core/eval`, return a function of `form`.
* `print-hook`: Given nREPL's print function, return a function of `value writer options`.
* `caught-hook`: Given `clojure.main/repl-caught`, return a function of `throwable`.

If the file exists and does not have the function of the hook, the button adds
that function to the end of the file.

The hook is installed when you close your editor, without a restart.

The config editor also sets the config key of the hook, which tells the server
which function to call:

```clojure
;; .cljconf/org.clojure/clojure-cli.repl.edn
{:print-hook dev.hooks/print-hook}
```

## Example

Pretty print all results:

```clojure
(ns dev.hooks
  (:require
    [clojure.pprint :as pprint]))

(defn print-hook [_default-print]
  (fn [value writer _options]
    (pprint/pprint value writer)))
```
