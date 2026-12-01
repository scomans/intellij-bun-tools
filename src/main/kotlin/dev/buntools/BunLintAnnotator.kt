package dev.buntools

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.codeInsight.intention.IntentionAction
import com.intellij.openapi.util.Iconable
import javax.swing.Icon
import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.ExternalAnnotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile
import com.intellij.util.execution.ParametersListUtil
import java.io.IOException
import java.nio.charset.StandardCharsets

/**
 * Runs `bun lint --stdin` on the editor buffer in the background and shows the
 * reported problems as editor highlights. Output is ESLint-style JSON, where
 * lines/columns are 1-based and fix ranges are UTF-16 offsets into the input.
 */
class BunLintAnnotator : ExternalAnnotator<BunLintAnnotator.Input, List<BunLintAnnotator.Problem>>() {

    class Input(
        val text: String,
        val path: String,
        val workDir: String?,
        val bun: String,
        val timeoutMs: Int,
        val extraArgs: List<String> = emptyList(),
    )

    class Fix(val start: Int, val end: Int, val text: String)

    class Problem(
        val line: Int,
        val column: Int,
        val endLine: Int,
        val endColumn: Int,
        val severity: Int,
        val message: String,
        val ruleId: String?,
        val fix: Fix?,
    )

    override fun collectInformation(file: PsiFile): Input? = inputFor(file, file.text)

    // Keep the 3-arg overload delegating to the 1-arg one (the platform default does the same).
    override fun collectInformation(file: PsiFile, editor: Editor, hasErrors: Boolean): Input? =
        collectInformation(file)

    override fun doAnnotate(info: Input?): List<Problem>? {
        if (info == null) return null
        val stdout = execute(info, emptyList(), ProgressManager.getInstance().progressIndicator)
        return stdout?.let { parse(it) }
    }

    override fun apply(file: PsiFile, annotationResult: List<Problem>?, holder: AnnotationHolder) {
        if (annotationResult.isNullOrEmpty()) return
        val doc = file.viewProvider.document ?: return
        for (p in annotationResult) {
            val start = offset(doc, p.line, p.column) ?: continue
            var end = offset(doc, p.endLine, p.endColumn) ?: start
            if (end <= start) end = minOf(start + 1, doc.textLength)
            if (end <= start) continue

            val severity = if (p.severity >= 2) HighlightSeverity.ERROR else HighlightSeverity.WARNING
            val text = if (p.ruleId != null) "${p.message} (bun lint: ${p.ruleId})" else p.message
            val builder = holder.newAnnotation(severity, text).range(TextRange(start, end))
            // One entry in Alt+Enter; the "disable" variants live in its submenu (Right arrow):
            // "Fix with bun lint" > [disable for this line, disable for the whole file].
            // Without an autofix, "disable for this line" becomes the entry and the file variant its submenu.
            val id = p.ruleId
            val main: IntentionAction? = when {
                p.fix != null -> BunLintFix(p.fix, id)
                id != null -> SuppressForLineFix(id, start)
                else -> null
            }
            main?.let { builder.withFix(it) }
            // The submenu of the quick fix: rule/all x line/file, like ESLint's.
            if (id != null) builder.problemGroup(BunProblemGroup(id, start, withLineForRule = p.fix != null))
            builder.create()
        }
    }

    private fun offset(doc: Document, line: Int, column: Int): Int? {
        val l = line - 1
        if (l < 0 || l >= doc.lineCount) return null
        val lineStart = doc.getLineStartOffset(l)
        val lineEnd = doc.getLineEndOffset(l)
        return (lineStart + (column - 1).coerceAtLeast(0)).coerceAtMost(lineEnd)
    }

    private fun parse(stdout: String): List<Problem>? {
        val text = stdout.trim()
        if (text.isEmpty()) return null
        val root: JsonElement = try {
            JsonParser.parseString(text)
        } catch (_: Exception) {
            return null
        }
        val results: JsonArray = when {
            root.isJsonArray -> root.asJsonArray
            root.isJsonObject && root.asJsonObject.get("results")?.isJsonArray == true ->
                root.asJsonObject.getAsJsonArray("results")
            else -> return null
        }
        val messages = results.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
            ?.get("messages")?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()

        return messages.mapNotNull { el ->
            val o = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val line = o.int("line") ?: return@mapNotNull null
            val col = o.int("column") ?: 1
            val fix = o.get("fix")?.takeIf { it.isJsonObject }?.asJsonObject?.let { f ->
                val range = f.get("range")?.takeIf { it.isJsonArray }?.asJsonArray
                val fixText = f.get("text")?.takeIf { it.isJsonPrimitive }?.asString
                if (range != null && range.size() == 2 && fixText != null) {
                    Fix(range[0].asInt, range[1].asInt, fixText)
                } else {
                    null
                }
            }
            Problem(
                line = line,
                column = col,
                endLine = o.int("endLine") ?: line,
                endColumn = o.int("endColumn") ?: col,
                severity = o.int("severity") ?: 1,
                message = o.get("message")?.takeIf { it.isJsonPrimitive }?.asString ?: "Lint problem",
                ruleId = o.get("ruleId")?.takeIf { it.isJsonPrimitive }?.asString,
                fix = fix,
            )
        }
    }

    private fun JsonObject.int(name: String): Int? =
        get(name)?.takeIf { it.isJsonPrimitive }?.asInt

    private class BunLintFix(
        private val fix: Fix,
        private val ruleId: String?,
    ) : IntentionAction, Iconable {
        override fun getIcon(flags: Int): Icon = BunIcons.Bun

        override fun getText(): String = if (ruleId != null) "Bun: Fix '$ruleId'" else "Bun: Fix problem"
        override fun getFamilyName(): String = "Bun lint"
        override fun isAvailable(project: Project, editor: Editor?, file: PsiFile?): Boolean =
            editor != null && fix.end <= editor.document.textLength
        override fun invoke(project: Project, editor: Editor?, file: PsiFile?) {
            val doc = editor?.document ?: return
            if (fix.start in 0..fix.end && fix.end <= doc.textLength) {
                doc.replaceString(fix.start, fix.end, fix.text)
            }
        }
        override fun startInWriteAction(): Boolean = true
    }

    companion object {
        private val LINT_EXTENSIONS = setOf("ts", "tsx", "mts", "cts", "js", "jsx", "mjs", "cjs")

        /** Cheap gate: is bun lint active for this file at all? Safe to call from action updates. */
        fun isActive(file: PsiFile): Boolean {
            val vf = file.virtualFile ?: return false
            val settings = BunToolsSettings.getInstance().state
            if (!settings.lintEnabled) return false
            if (vf.extension?.lowercase() !in LINT_EXTENSIONS) return false
            if (BunLocator.resolveWorkDir(vf, file.project) == null) return false
            return BunLocator.resolve() != null
        }

        fun inputFor(file: PsiFile, text: String): Input? {
            val vf = file.virtualFile ?: return null
            val settings = BunToolsSettings.getInstance().state
            if (!settings.lintEnabled) return null
            if (vf.extension?.lowercase() !in LINT_EXTENSIONS) return null
            val workDir = BunLocator.resolveWorkDir(vf, file.project) ?: return null
            val bun = BunLocator.resolve() ?: return null
            return Input(
                text = text,
                path = vf.path,
                workDir = workDir,
                bun = bun,
                timeoutMs = settings.timeoutSeconds.coerceIn(1, 600) * 1000,
                extraArgs = ParametersListUtil.parse(settings.extraLintOptions),
            )
        }

        /**
         * Runs `bun lint --stdin ... -f json [extraArgs]` and returns stdout, or null on
         * timeout, cancellation or when bun can't be started.
         */
        fun execute(info: Input, extraArgs: List<String>, indicator: ProgressIndicator?): String? {
            val cmd = GeneralCommandLine(
                listOf(
                    info.bun, "lint", "--no-script", "--stdin", "--stdin-filename", info.path, "-f", "json",
                ) + info.extraArgs + extraArgs,
            ).withCharset(StandardCharsets.UTF_8)
            info.workDir?.let { cmd.withWorkDirectory(it) }

            return try {
                val handler = CapturingProcessHandler(cmd)
                handler.processInput.use { it.write(info.text.toByteArray(StandardCharsets.UTF_8)) }
                val out = if (indicator != null) {
                    handler.runProcessWithProgressIndicator(indicator, info.timeoutMs)
                } else {
                    handler.runProcess(info.timeoutMs)
                }
                if (out.isTimeout || out.isCancelled) null else out.stdout
            } catch (_: ExecutionException) {
                null
            } catch (_: IOException) {
                null
            }
        }
    }
}
