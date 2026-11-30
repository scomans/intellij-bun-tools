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

        /** Only take over formatting when a bunfig.toml exists above the file. */
        var requireBunfig: Boolean = true

        /** Comma-separated list of file extensions (no dots) that bun fmt should handle. */
        var extensions: String = DEFAULT_EXTENSIONS

        var timeoutSeconds: Int = 15

        /** Highlight problems reported by `bun lint` in JS/TS editors. */
        var lintEnabled: Boolean = true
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
