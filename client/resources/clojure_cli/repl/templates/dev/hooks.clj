(ns dev.hooks)

;; Docs: https://github.com/clojure/clojure-cli.repl/blob/main/doc/hooks.md

(defn eval-hook [default-eval]
  (fn [form]
    (default-eval form)))

(defn print-hook [default-print]
  (fn [value writer _options]
    (default-print value writer)))

(defn caught-hook [default-caught]
  (fn [throwable]
    (default-caught throwable)))
