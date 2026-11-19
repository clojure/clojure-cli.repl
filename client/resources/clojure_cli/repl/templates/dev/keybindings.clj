(ns dev.keybindings
  (:require
    [clojure-cli.repl.api.input :as input]))

;; Docs: https://github.com/clojure/clojure-cli.repl/blob/main/doc/keys.md

(defn install [reader]
  ;; Example: a command that inserts a UUID at the cursor, on C-t
  (input/add-command reader "insert-uuid"
                     (fn [] (.write (.getBuffer reader) (str (random-uuid))))
                     {:key "C-t"}))
