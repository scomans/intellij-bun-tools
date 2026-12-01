package dev.buntools

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.formatting.service.AsyncDocumentFormattingService
import com.intellij.formatting.service.AsyncFormattingRequest
import com.intellij.formatting.service.FormattingService
import com.intellij.psi.PsiFile
import com.intellij.util.execution.ParametersListUtil
import java.io.IOException
import java.nio.charset.StandardCharsets

/**
 * Routes Reformat Code (and reformat-on-save) through `bun fmt --stdin-filepath`.
 * The editor buffer is piped via stdin, so unsaved changes are formatted and
 * nothing is written to disk by bun.
 */
class BunFormattingService : AsyncDocumentFormattingService() {

    // Whole-file formatting only: bun fmt has no documented range support (no FORMAT_FRAGMENTS).
    // AD_HOC_FORMATTING makes the platform also use this service for formatting that doesn't go
    // through an open editor: Reformat Code on folders/modules in the Project view, Code Cleanup,
    // and reformat-on-commit. Without it those fall back to the built-in formatter.
    override fun getFeatures(): Set<FormattingService.Feature> =
        setOf(FormattingService.Feature.AD_HOC_FORMATTING)

    override fun getNotificationGroupId(): String = "Bun Tools"

    override fun getName(): String = "bun fmt"

    override fun canFormat(file: PsiFile): Boolean {
        val vf = file.virtualFile ?: return false
        val settings = BunToolsSettings.getInstance()
        if (!settings.state.formatEnabled) return false
        val ext = vf.extension?.lowercase() ?: return false
        if (ext !in settings.extensionSet()) return false
        // Disabled, no config in range, or outside the manual working directories: stay out of the way.
        if (BunLocator.resolveWorkDir(vf, file.project) == null) return false
        // If bun is missing, decline so the built-in formatter keeps working.
        return BunLocator.resolve() != null
    }

    override fun createFormattingTask(request: AsyncFormattingRequest): FormattingTask? {
        val context = request.context
        val vf = context.containingFile.virtualFile ?: return null
        val bun = BunLocator.resolve() ?: return null
        val timeoutMs = BunToolsSettings.getInstance().state.timeoutSeconds
            .coerceIn(1, 600) * 1000

        val workDir = BunLocator.resolveWorkDir(vf, context.project) ?: return null

        // --no-script: ignore a package.json "fmt" script so we always run the real formatter.
        val extra = ParametersListUtil.parse(BunToolsSettings.getInstance().state.extraFmtOptions)
        val cmd = GeneralCommandLine(
            listOf(bun, "fmt", "--no-script") + extra + listOf("--stdin-filepath", vf.path),
        ).withCharset(StandardCharsets.UTF_8).withWorkDirectory(workDir)

        // File opted out via "// bun-fmt-disable-file": hand the text back unchanged.
        if (BunFormatPragmas.hasFileDisable(request.documentText)) {
            return object : FormattingTask {
                override fun run() = request.onTextReady(request.documentText)
                override fun cancel(): Boolean = true
                override fun isRunUnderProgress(): Boolean = false
            }
        }

        val input = request.documentText.toByteArray(StandardCharsets.UTF_8)

        return object : FormattingTask {
            @Volatile private var handler: CapturingProcessHandler? = null
            @Volatile private var cancelled = false

            override fun run() {
                try {
                    val h = CapturingProcessHandler(cmd)
                    handler = h
                    if (cancelled) {
                        h.destroyProcess()
                        return
                    }
                    h.processInput.use { it.write(input) }
                    val out = h.runProcess(timeoutMs)
                    when {
                        cancelled || out.isCancelled -> Unit
                        out.isTimeout ->
                            request.onError("bun fmt", "Timed out after ${timeoutMs / 1000}s")
                        out.exitCode == 0 -> request.onTextReady(out.stdout)
                        else -> request.onError(
                            "bun fmt failed",
                            out.stderr.trim().ifEmpty { "Exit code ${out.exitCode}" },
                        )
                    }
                } catch (e: ExecutionException) {
                    request.onError("bun fmt", e.message ?: "Could not start bun")
                } catch (e: IOException) {
                    if (!cancelled) request.onError("bun fmt", e.message ?: "I/O error talking to bun")
                }
            }

            override fun cancel(): Boolean {
                cancelled = true
                handler?.destroyProcess()
                return true
            }

            override fun isRunUnderProgress(): Boolean = true
        }
    }
}
