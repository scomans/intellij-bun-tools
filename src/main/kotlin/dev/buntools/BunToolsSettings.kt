package dev.buntools

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.util.xmlb.XmlSerializerUtil

@State(name = "BunToolsSettings", storages = [Storage("bunTools.xml")])
class BunToolsSettings : PersistentStateComponent<BunToolsSettings.State> {

    class State {
        /** Absolute path to the bun executable. Empty means auto-detect. */
        var bunPath: String = ""

        var mode: Mode = Mode.AUTOMATIC

        /** Manual mode: semicolon-separated directories or globs (relative to the project root). Empty = detect. */
        var workingDirectories: String = ""

        /** Manual mode: a bunfig.toml to use for every file (bun runs in its directory). Empty = automatic search. */
        var configFile: String = ""

        /** Extra command-line options appended to every `bun fmt` / `bun lint` call. */
        var extraFmtOptions: String = ""
        var extraLintOptions: String = ""

        /** Format with bun fmt (Reformat Code, reformat on save, folders, commit). */
        var formatEnabled: Boolean = true

        /** Comma-separated list of file extensions (no dots) that bun fmt should handle. */
        var extensions: String = DEFAULT_EXTENSIONS

        var timeoutSeconds: Int = 15

        /** Highlight problems reported by `bun lint` in JS/TS editors. */
        var lintEnabled: Boolean = true
    }

    enum class Mode {
        /** Bun Tools does nothing. */
        DISABLED,

        /** Active for files that have a bunfig.toml above them; the nearest one is used. */
        AUTOMATIC,

        /** Working directories, config file and extra options are configured by hand. */
        MANUAL,
    }

    private var state = State()

    override fun getState(): State = state

    override fun loadState(state: State) {
        XmlSerializerUtil.copyBean(state, this.state)
    }

    fun extensionSet(): Set<String> =
        state.extensions.split(',', ' ', ';')
            .map { it.trim().trimStart('.').lowercase() }
            .filter { it.isNotEmpty() }
            .toSet()

    companion object {
        const val DEFAULT_EXTENSIONS = "ts,tsx,mts,cts,js,jsx,mjs,cjs,json,jsonc,css,html,md,yaml,yml"

        fun getInstance(): BunToolsSettings =
            ApplicationManager.getApplication().getService(BunToolsSettings::class.java)
    }
}
