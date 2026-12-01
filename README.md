# Bun Tools (WebStorm / IntelliJ Platform plugin)

Replaces the built-in formatter with `bun fmt` for Reformat Code (Ctrl+Alt+L / ⌥⌘L)
and "Reformat code" on save.

## How it works

`BunFormattingService` extends `AsyncDocumentFormattingService` and is registered as a
`formattingService` with `order="first"`. For each file it claims, it runs:

```
bun fmt --no-script --stdin-filepath <file path>
```

The editor buffer is piped on stdin (so unsaved changes are formatted); the formatted text
comes back on stdout and the platform applies it with undo support. `--stdin-filepath` selects
the language and `bunfig.toml` `[fmt]` options. `--no-script` stops a `package.json` `fmt`
script from hijacking the call.

The service declines (falls back to the IDE formatter) when:

- the file's extension isn't in the configured list,
- "Only in projects containing a bunfig.toml" is on and none exists above the file, or
- no bun binary can be found.

Bun is looked up in: the configured path, `PATH`, `$BUN_INSTALL/bin`, `~/.bun/bin`, Homebrew paths.

## Linting

`BunLintAnnotator` (an `ExternalAnnotator` on JavaScript, which covers TypeScript/JSX/TSX) runs
`bun lint --no-script --stdin --stdin-filename <file> -f json` on the editor buffer in the
background and shows errors/warnings as editor highlights. Rules with an autofix get a
"Fix with bun lint" quick fix (Alt+Enter). Same bunfig.toml gating as the formatter; toggle in settings.

Extras:

- **Fix All with bun lint**: editor context menu and Code menu; applies all autofixes via `--fix-dry-run` as one undoable edit.
- **Suppress**: per problem, "Disable '<rule>' for this line / the whole file" (`eslint-disable-next-line` / `eslint-disable`, which bun lint honors).
- **Formatting opt-outs** (Alt+Enter in JS/TS): "Exclude this line from bun fmt" toggles `// prettier-ignore`;
  "Disable bun fmt for this file" toggles `// bun-fmt-disable-file` (understood by this plugin only, not the bun CLI).

## Build and run

Requires JDK 21 and Gradle 8.13+ (or open the folder in IntelliJ IDEA, which sets this up).

```
gradle wrapper        # once, to generate gradlew
./gradlew runIde      # sandbox WebStorm with the plugin
./gradlew buildPlugin # zip in build/distributions
```

Install the zip via Settings | Plugins | ⚙ | Install Plugin from Disk.

## Updates via GitHub

The repository doubles as a custom plugin repository (it must be public for the IDE to read it).

Install once: Settings | Plugins | ⚙ | Manage Plugin Repositories | + and add

```
https://raw.githubusercontent.com/scomans/intellij-bun-tools/main/updatePlugins.xml
```

Then install "Bun Tools" from the Marketplace tab; the IDE offers new versions automatically.

Release: push a tag, e.g. `git tag v0.2.0 && git push origin v0.2.0`. The workflow in
`.github/workflows/release.yml` builds the zip, creates the GitHub release and updates
`updatePlugins.xml`. The version comes from the tag and must increase with every release.

## Settings

Settings | Tools | Bun Tools, modeled on the ESLint page:

- **Disable Bun Tools**: formatter and linter stay off.
- **Automatic**: active where a bunfig.toml exists in the file's folder or above; bun runs in the folder of the
  nearest one, so with nested bunfig.toml files the nearest wins (bun does not merge them).
- **Manual**: working directories (paths/globs relative to the project root; only files below them are handled),
  an explicit bunfig.toml (bun runs in its folder), and extra options for `bun fmt` / `bun lint`.

Also: bun path, timeout, file extensions, and switches for formatting and linting.

## Limitations

- Whole-file only; selection formatting formats the full file (bun fmt has no documented range flag).
- Optimize Imports and Rearrange Code stay on the IDE's engines.
- If WebStorm's Prettier integration has "on Reformat Code" enabled, this plugin still wins
  (`order="first"`), but turn Prettier's option off to avoid confusion.
