package dev.buntools

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.formatting.service.AsyncDocumentFormattingService
import com.intellij.formatting.service.AsyncFormattingRequest
import com.intellij.formatting.service.FormattingService
import com.intellij.psi.PsiFile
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
        val state = BunToolsSettings.getInstance().state
        val ext = vf.extension?.lowercase() ?: return false
        if (ext !in BunToolsSettings.getInstance().extensionSet()) return false
        if (state.requireBunfig && BunLocator.findBunfigDir(vf) == null) return false
        // If bun is missing, decline so the built-in formatter keeps working.
        return BunLocator.resolve() != null
    }

    override fun createFormattingTask(request: AsyncFormattingRequest): FormattingTask? {
        val context = request.context
        val vf = context.containingFile.virtualFile ?: return null
        val bun = BunLocator.resolve() ?: return null
        val timeoutMs = BunToolsSettings.getInstance().state.timeoutSeconds
            .coerceIn(1, 600) * 1000

        val workDir = BunLocator.findBunfigDir(vf)?.path
            ?: context.project.basePath
            ?: vf.parent?.path

        // --no-script: ignore a package.json "fmt" script so we always run the real formatter.
        val cmd = GeneralCommandLine(bun, "fmt", "--no-script", "--stdin-filepath", vf.path)
            .withCharset(StandardCharsets.UTF_8)
        if (workDir != null) cmd.withWorkDirectory(workDir)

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
