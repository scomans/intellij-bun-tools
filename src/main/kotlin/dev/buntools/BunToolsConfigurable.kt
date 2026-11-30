package dev.buntools

import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.BoundSearchableConfigurable
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.bindIntText
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel

class BunToolsConfigurable :
    BoundSearchableConfigurable("Bun Tools", "dev.buntools.settings") {

    override fun createPanel(): DialogPanel {
        val state = BunToolsSettings.getInstance().state
        val detected = BunLocator.resolve() ?: "not found"

        return panel {
            group("General") {
                row("Bun executable:") {
                    textFieldWithBrowseButton(
                        FileChooserDescriptorFactory.singleFile().withTitle("Select Bun Executable"),
                    )
                        .bindText(state::bunPath)
                        .align(AlignX.FILL)
                        .comment("Leave empty to auto-detect (currently: $detected)")
                }
                row("Timeout (seconds):") {
                    intTextField(1..600).bindIntText(state::timeoutSeconds)
                }
                row {
                    checkBox("Only in projects containing a bunfig.toml")
                        .bindSelected(state::requireBunfig)
                        .comment("When off, bun fmt and bun lint run in every project.")
                }
            }

            group("Formatting (bun fmt)") {
                row("File extensions:") {
                    textField()
                        .bindText(state::extensions)
                        .align(AlignX.FILL)
                        .comment(
                            "Comma-separated, without dots. Reformat Code and reformat on save use bun fmt for these. " +
                                "Disable WebStorm's Prettier \"on Reformat Code\" to avoid confusion.",
                        )
                }
            }

            group("Linting (bun lint)") {
                row {
                    checkBox("Highlight problems in JavaScript/TypeScript files")
                        .bindSelected(state::lintEnabled)
                        .comment("Runs in the background while you type; rules with an autofix offer a quick fix (Alt+Enter).")
                }
            }
        }
    }
}
