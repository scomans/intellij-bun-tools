package dev.buntools

import com.intellij.codeInsight.intention.IntentionAction
import com.intellij.openapi.util.Iconable
import javax.swing.Icon
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile

internal object BunFormatPragmas {
    /** File-level opt-out understood by this plugin only (bun fmt itself has no such pragma). */
    const val FILE_DISABLE = "// bun-fmt-disable-file"

    /** Prettier-style comment that bun fmt honors for the next statement. */
    const val NEXT_IGNORE = "// prettier-ignore"

    private const val FILE_PRAGMA_SCAN_LINES = 5

    fun hasFileDisable(text: CharSequence): Boolean =
        text.lineSequence().take(FILE_PRAGMA_SCAN_LINES).any { it.trim() == FILE_DISABLE }

    fun isJsFamily(file: PsiFile): Boolean =
        file.virtualFile?.extension?.lowercase() in setOf("ts", "tsx", "mts", "cts", "js", "jsx", "mjs", "cjs")
}

private fun Document.lineText(line: Int): String =
    getText(TextRange(getLineStartOffset(line), getLineEndOffset(line)))

/** Intention: toggles `// prettier-ignore` above the caret's line so bun fmt skips that statement. */
class BunFormatIgnoreLineIntention : IntentionAction, Iconable {
    override fun getIcon(flags: Int): Icon = BunIcons.Bun

    private var text = "Exclude this line from bun fmt"

    override fun getText(): String = text
    override fun getFamilyName(): String = "Bun Tools: formatting"
    override fun startInWriteAction(): Boolean = true

    override fun isAvailable(project: Project, editor: Editor?, file: PsiFile?): Boolean {
        if (editor == null || file == null || !BunFormatPragmas.isJsFamily(file)) return false
        val doc = editor.document
        if (doc.lineCount == 0) return false
        text = if (hasIgnoreAbove(doc, editor)) {
            "Format this line with bun fmt again (remove prettier-ignore)"
        } else {
            "Exclude this line from bun fmt (prettier-ignore)"
        }
        return true
    }

    override fun invoke(project: Project, editor: Editor?, file: PsiFile?) {
        val doc = editor?.document ?: return
        val line = doc.getLineNumber(editor.caretModel.offset)
        if (hasIgnoreAbove(doc, editor)) {
            // Remove the whole previous line, including its line break.
            doc.deleteString(doc.getLineStartOffset(line - 1), doc.getLineStartOffset(line))
        } else {
            val indent = doc.lineText(line).takeWhile { it == ' ' || it == '\t' }
            doc.insertString(doc.getLineStartOffset(line), "$indent${BunFormatPragmas.NEXT_IGNORE}\n")
        }
    }

    private fun hasIgnoreAbove(doc: Document, editor: Editor): Boolean {
        val line = doc.getLineNumber(editor.caretModel.offset)
        return line > 0 && doc.lineText(line - 1).trim() == BunFormatPragmas.NEXT_IGNORE
    }
}

/** Intention: toggles `// bun-fmt-disable-file` at the top, which makes Bun Tools skip formatting the file. */
class BunFormatDisableFileIntention : IntentionAction, Iconable {
    override fun getIcon(flags: Int): Icon = BunIcons.Bun

    private var text = "Disable bun fmt for this file"

    override fun getText(): String = text
    override fun getFamilyName(): String = "Bun Tools: formatting"
    override fun startInWriteAction(): Boolean = true

    override fun isAvailable(project: Project, editor: Editor?, file: PsiFile?): Boolean {
        if (editor == null || file == null || !BunFormatPragmas.isJsFamily(file)) return false
        text = if (BunFormatPragmas.hasFileDisable(editor.document.charsSequence)) {
            "Enable bun fmt for this file again"
        } else {
            "Disable bun fmt for this file (${BunFormatPragmas.FILE_DISABLE})"
        }
        return true
    }

    override fun invoke(project: Project, editor: Editor?, file: PsiFile?) {
        val doc = editor?.document ?: return
        val scan = minOf(doc.lineCount, 5)
        val existing = (0 until scan).firstOrNull { doc.lineText(it).trim() == BunFormatPragmas.FILE_DISABLE }
        if (existing != null) {
            val end = if (existing + 1 < doc.lineCount) doc.getLineStartOffset(existing + 1) else doc.textLength
            doc.deleteString(doc.getLineStartOffset(existing), end)
        } else {
            doc.insertString(afterShebang(doc), "${BunFormatPragmas.FILE_DISABLE}\n")
        }
    }
}
