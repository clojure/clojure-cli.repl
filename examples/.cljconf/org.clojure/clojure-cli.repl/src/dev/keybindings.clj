(ns dev.keybindings
  (:require [clojure-cli.repl.api.input :as input]))

(defn install [reader]
  (input/bind-key reader (input/key-sequence "C-t")
                  (input/widget
                    (fn [] (.write (.getBuffer reader) (str (random-uuid)))))))
