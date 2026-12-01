package dev.buntools

import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.BoundSearchableConfigurable
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.MutableProperty
import com.intellij.ui.dsl.builder.bind
import com.intellij.ui.dsl.builder.bindIntText
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.layout.selected

class BunToolsConfigurable :
    BoundSearchableConfigurable("Bun Tools", "dev.buntools.settings") {

    override fun createPanel(): DialogPanel {
        val state = BunToolsSettings.getInstance().state
        val detected = BunLocator.resolve() ?: "not found"

        return panel {
            // Same three-way choice as WebStorm's ESLint page.
            lateinit var manualRadio: com.intellij.ui.dsl.builder.Cell<javax.swing.JRadioButton>
            buttonsGroup {
                row {
                    radioButton("Disable Bun Tools", BunToolsSettings.Mode.DISABLED)
                }
                row {
                    radioButton("Automatic Bun configuration", BunToolsSettings.Mode.AUTOMATIC)
                        .comment(
                            "Active for files that have a bunfig.toml in their folder or above. " +
                                "With nested bunfig.toml files the nearest one is used.",
                        )
                }
                row {
                    manualRadio = radioButton("Manual Bun configuration", BunToolsSettings.Mode.MANUAL)
                }
            }.bind(
                object : MutableProperty<BunToolsSettings.Mode> {
                    override fun get(): BunToolsSettings.Mode = state.mode
                    override fun set(value: BunToolsSettings.Mode) {
                        state.mode = value
                    }
                },
                BunToolsSettings.Mode::class.java,
            )

            indent {
                row("Working directories:") {
                    textFieldWithBrowseButton(
                        FileChooserDescriptorFactory.singleDir().withTitle("Select Working Directory"),
                    )
                        .bindText(state::workingDirectories)
                        .align(AlignX.FILL)
                        .comment(
                            "Paths or glob patterns, semicolon-separated, relative to the project root. " +
                                "Only files below them are handled. Keep empty to detect by the nearest bunfig.toml.",
                        )
                }.enabledIf(manualRadio.component.selected)
                row("Configuration file:") {
                    textFieldWithBrowseButton(
                        FileChooserDescriptorFactory.singleFile().withTitle("Select bunfig.toml"),
                    )
                        .bindText(state::configFile)
                        .align(AlignX.FILL)
                        .comment("A bunfig.toml for all files (bun runs in its folder). Keep empty for automatic search.")
                }.enabledIf(manualRadio.component.selected)
                row("Extra bun fmt options:") {
                    expandableTextField()
                        .bindText(state::extraFmtOptions)
                        .align(AlignX.FILL)
                        .comment("For example: --print-width=100 --single-quote")
                }.enabledIf(manualRadio.component.selected)
                row("Extra bun lint options:") {
                    expandableTextField()
                        .bindText(state::extraLintOptions)
                        .align(AlignX.FILL)
                        .comment("For example: --type-aware --quiet")
                }.enabledIf(manualRadio.component.selected)
            }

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
            }

            group("Formatting (bun fmt)") {
                row {
                    checkBox("Format with bun fmt")
                        .bindSelected(state::formatEnabled)
                }
                row("File extensions:") {
                    textField()
                        .bindText(state::extensions)
                        .align(AlignX.FILL)
                        .comment(
                            "Comma-separated, without dots. Reformat Code, reformat on save and folder reformatting " +
                                "use bun fmt for these. Disable WebStorm's Prettier \"on Reformat Code\" to avoid confusion.",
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
