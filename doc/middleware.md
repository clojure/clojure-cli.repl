# Middleware

nREPL middleware runs in the server. Your own middleware can add data to each
eval response, where the [prompt](prompts.md#server-data) and [your commands](keys.md#your-own-commands) can read it. Third-party middleware,
such as cider-nrepl, adds its own operations.

## Your own middleware

Open the [config editor](configuration.md#config-editor). On the Hooks tab, press the button next to `:middleware`.
This creates `src/dev/middleware.clj` in your config directory, with two examples,
and opens it in your editor.

The middleware is installed when you close your editor, without a restart.

The config editor also adds the middleware to the `:middleware` config key, which
takes a vector of qualified symbols:

```clojure
;; .cljconf/org.clojure/clojure-cli.repl.edn
{:middleware [dev.middleware/middleware]}
```

When `:middleware` has entries, the Hooks tab has one button for each entry.
Press one to edit the source file of the entry, or to remove the entry from
the config key.

## Adding data to responses

`clojure-cli.repl.middleware/assoc-response` is a convenience function to
assoc values onto each eval's response map. The client reads response values
at `clojure-cli.repl.api.session/last-response`.

```clojure
(ns dev.middleware
  (:require
    [clojure-cli.repl.middleware :as mw]))

(def heap
  (mw/assoc-response
    (fn []
      (let [runtime (Runtime/getRuntime)]
        {:clojure-cli.repl/heap-used (- (.totalMemory runtime) (.freeMemory runtime))
         :clojure-cli.repl/heap-max (.maxMemory runtime)}))))
```

Your map keys share the response with nREPL's own keys, so namespacing them is recommended.
The values must survive nREPL's bencode wire encoding, so use strings or integers.

## Any nREPL middleware

`assoc-response` covers the common case of adding values after the eval
completes. If that does not meet your needs, `:middleware` accepts any nREPL
middleware. For example, `timing` in the [middleware template](../client/resources/clojure_cli/repl/templates/dev/middleware.clj)
must capture the start time before the eval runs.

## Third-party middleware

Add the dependency to the `:clojure-cli.repl/server` alias, see
[Dependencies](configuration.md#dependencies), and restart the REPL to load it:

```clojure
;; .cljconf/org.clojure/clojure-cli.repl/deps.edn
{:paths ["src"]
 :aliases {:clojure-cli.repl/server {:extra-deps {cider/cider-nrepl {:mvn/version "0.62.2"}}}}}
```

Then add its symbol to `:middleware`. A symbol can name one middleware or a var
that holds a vector of middleware symbols, such as `cider.nrepl/cider-middleware`:

```clojure
;; .cljconf/org.clojure/clojure-cli.repl.edn
{:middleware [cider.nrepl/cider-middleware dev.middleware/middleware]}
```

After you edit `:middleware` by hand, run the
[`reload-config` command](keys.md#built-in-commands) to install it without a restart.

A symbol marked `^:optional` is used when its namespace and var are found, and
skipped when they are not. Any unmarked symbol that is not found is an error.
At startup the REPL does not start. At a reload the REPL shows the error and
keeps the middleware it had.

```clojure
;; .cljconf/org.clojure/clojure-cli.repl.edn
{:middleware [^:optional org.corfield.rephrase.nrepl/wrap-rephrase]}
```

## Middleware from a launcher

A launcher can add middleware without changing the user's configuration.
Middleware symbols provided after the `repl` argument are appended to
`:middleware`. Dependencies must be on the server classpath, for example through `-Sdeps`.

```
clojure -Sdeps '{:deps {io.github.clojure/clojure-cli.repl-server {:mvn/version "0.2.3"} cider/cider-nrepl {:mvn/version "0.62.2"}}}' -M -m clojure-cli.repl.server repl cider.nrepl/cider-middleware
```
