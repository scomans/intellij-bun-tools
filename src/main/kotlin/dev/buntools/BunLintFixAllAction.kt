package dev.buntools

import com.google.gson.JsonParser
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil

/**
 * Editor context menu / Code menu action: applies every autofix that `bun lint`
 * offers for the current file (via `--fix-dry-run`, so bun never writes to disk)
 * as a single undoable edit.
 */
class BunLintFixAllAction : AnAction(), DumbAware {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val file = e.getData(CommonDataKeys.PSI_FILE)
        val editor = e.getData(CommonDataKeys.EDITOR)
        e.presentation.isEnabledAndVisible =
            e.project != null && editor != null && file != null && BunLintAnnotator.isActive(file)
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return
        val file = e.getData(CommonDataKeys.PSI_FILE) ?: return
        val doc = editor.document
        val original = doc.text
        val stamp = doc.modificationStamp
        val info = BunLintAnnotator.inputFor(file, original) ?: return

        ProgressManager.getInstance().run(object : Task.Backgroundable(project, "Running bun lint --fix", true) {
            private var fixed: String? = null
            private var failed = false

            override fun run(indicator: ProgressIndicator) {
                val stdout = BunLintAnnotator.execute(info, listOf("--fix-dry-run"), indicator)
                if (stdout == null) {
                    failed = true
                    return
                }
                fixed = parseOutput(stdout, original)
                if (fixed == null) failed = true
            }

            override fun onSuccess() {
                when {
                    failed -> notify(project, "bun lint did not return a result.", NotificationType.WARNING)
                    doc.modificationStamp != stamp ->
                        notify(project, "The file changed while bun lint was running; nothing was applied.", NotificationType.WARNING)
                    else -> {
                        val result = StringUtil.convertLineSeparators(fixed!!)
                        if (result == original) {
                            notify(project, "No fixable problems found.", NotificationType.INFORMATION)
                        } else {
                            val caret = editor.caretModel.offset
                            WriteCommandAction.runWriteCommandAction(
                                project, "Fix All with bun lint", null,
                                { doc.replaceString(0, doc.textLength, result) },
                                file,
                            )
                            editor.caretModel.moveToOffset(caret.coerceAtMost(doc.textLength))
                        }
                    }
                }
            }
        })
    }

    private fun parseOutput(stdout: String, unchanged: String): String? = try {
        val root = JsonParser.parseString(stdout.trim())
        val first = when {
            root.isJsonArray -> root.asJsonArray.firstOrNull()
            root.isJsonObject -> root.asJsonObject.getAsJsonArray("results")?.firstOrNull()
            else -> null
        }
        first?.takeIf { it.isJsonObject }?.asJsonObject?.get("output")
            ?.takeIf { it.isJsonPrimitive }?.asString
            // No "output" field means bun lint had nothing to fix: report the text as unchanged.
            ?: if (first != null && first.isJsonObject) unchanged else null
    } catch (_: Exception) {
        null
    }

    private fun notify(project: Project, message: String, type: NotificationType) {
        NotificationGroupManager.getInstance().getNotificationGroup("Bun Tools")
            .createNotification(message, type)
            .notify(project)
    }
}
