(ns clojure-cli.repl.config)

(set! *warn-on-reflection* true)

(def defaults
  {:print-length nil
   :print-level nil
   :print-meta false
   :print-namespace-maps true
   :warn-on-reflection false
   :unchecked-math false
   :assert true
   :follow-editor-ns false
   :echo-editor-code true
   :editing-mode :emacs
   :bracket-pairs false
   :history :user
   :command-browser "C-x p"
   :paredit/slurp-forward "C-x )"
   :paredit/slurp-forward-fully "C-x >"
   :paredit/slurp-backward "C-x ("
   :paredit/slurp-backward-fully "C-x <"
   :paredit/barf-forward "C-x }"
   :paredit/barf-backward "C-x {"
   :paredit/splice "C-x s"
   :paredit/splice-killing-forward "C-x f"
   :paredit/splice-killing-backward "C-x b"
   :paredit/raise "C-x r"
   :paredit/kill "C-k"
   :paredit/split "C-x S"
   :paredit/join "C-x J"
   :paredit/move-to-prev "C-x P"
   :paredit/wrap-list "C-x w"
   :paredit/wrap-vector "C-x ["
   :paredit/wrap-map "C-x m"
   :paredit/wrap-set "C-x #"})

(def command-keys
  [:eval-form-at-cursor
   :doc-at-cursor
   :inspect
   :command-browser
   :config-editor
   :reload-config
   :paredit/slurp-forward
   :paredit/slurp-forward-fully
   :paredit/slurp-backward
   :paredit/slurp-backward-fully
   :paredit/barf-forward
   :paredit/barf-backward
   :paredit/splice
   :paredit/splice-killing-forward
   :paredit/splice-killing-backward
   :paredit/raise
   :paredit/kill
   :paredit/split
   :paredit/join
   :paredit/move-to-prev
   :paredit/wrap-list
   :paredit/wrap-vector
   :paredit/wrap-map
   :paredit/wrap-set])

(def config (atom {}))
