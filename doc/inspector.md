# Inspector

The `inspect` command opens the inspector on the last result `*1`, from the REPL
or an [editor](editors.md). Run it from the [command browser](keys.md#command-browser), or give it a [key](keys.md#built-in-commands):

```clojure
;; .cljconf/org.clojure/clojure-cli.repl.edn
{:inspect "C-x i"}
```

The top line shows the traversal path and the type of the current value.
The body lists the entries as `key` · `value` or as a table when the entries are uniform.
Pressing `v` switches between the list and the table.
The footer is context-aware and displays the available commands.

## datafy and nav

The inspector shows the `datafy` of the current value and opens an entry with `nav`.
Extend [`datafy` and `nav`](https://clojure.github.io/clojure/clojure.datafy-api.html) for your own types, and the inspector navigates their values as data.

## Metadata

The footer shows `m meta` when the current value has metadata. Pressing `m`
displays the metadata as a value you can navigate.

## Define a value

Pressing `d` asks for a name. `RET` defs the current value under that name in
the current namespace, and `ESC` cancels. The new var carries `:browse-path` metadata containing the keys from `*1` to the value.
