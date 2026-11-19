(ns ^:deprecated clojure-cli.repl.api
  "Deprecated. Use instead:
      clojure-cli.repl.api.input
      clojure-cli.repl.api.output,
      clojure-cli.repl.api.session."
  (:require
    [clojure-cli.repl.api.input :as input]
    [clojure-cli.repl.api.output :as output]
    [clojure-cli.repl.api.session :as session]))

(def reader output/reader)
(def terminal output/terminal)
(def terminal-width output/width)
(def terminal-height output/height)
(def print-above output/print-above)
(def show-below output/show-below)
(def page output/page)

(def current-ns session/current-ns)
(def last-response session/last-response)
(def session session/session)
(def eval-code session/eval-code)

(def widget input/widget)
(def key-sequence input/key-sequence)
(def bind-key input/bind-key)
