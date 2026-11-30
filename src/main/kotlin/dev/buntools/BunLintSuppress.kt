package dev.buntools

import com.intellij.codeInsight.intention.IntentionAction
import com.intellij.codeInsight.intention.CustomizableIntentionAction
import com.intellij.codeInspection.SuppressIntentionAction
import com.intellij.codeInspection.SuppressableProblemGroup
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Iconable
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import javax.swing.Icon

// Group 2 is empty for a bare directive, which already disables every rule.
private val NEXT_LINE_COMMENT = Regex("""^(\s*)//\s*eslint-disable-next-line(?:\s+(.*?))?\s*$""")
private val FILE_COMMENT = Regex("""^/\*\s*eslint-disable(?:\s+([^*]*?))?\s*\*/\s*$""")

private fun Document.lineText(line: Int): String =
    getText(TextRange(getLineStartOffset(line), getLineEndOffset(line)))

private fun ruleList(text: String): List<String> =
    text.split(',').map { it.trim() }.filter { it.isNotEmpty() }

private fun lineText(ruleId: String?): String =
    if (ruleId != null) "Suppress '$ruleId' for current line" else "Suppress all rules for current line"

private fun fileText(ruleId: String?): String =
    if (ruleId != null) "Suppress '$ruleId' for current file" else "Suppress all rules for current file"

/**
 * Suppresses one line. [ruleId] == null suppresses all rules (`// eslint-disable-next-line`),
 * otherwise only that rule. bun lint honors these comments.
 */
internal fun suppressForLine(doc: Document, ruleId: String?, offset: Int) {
    if (offset > doc.textLength) return
    val line = doc.getLineNumber(offset)
    val indent = doc.lineText(line).takeWhile { it == ' ' || it == '\t' }

    if (line > 0) {
        val prevLine = line - 1
        val prev = doc.lineText(prevLine)
        val m = NEXT_LINE_COMMENT.matchEntire(prev)
        // Merge into an existing directive unless it carries a "-- reason" suffix.
        if (m != null && " -- " !in prev) {
            val existing = m.groupValues[2]
            when {
                existing.isEmpty() -> Unit // already suppresses all rules
                ruleId == null -> doc.replaceString(
                    doc.getLineStartOffset(prevLine), doc.getLineEndOffset(prevLine),
                    "${m.groupValues[1]}// eslint-disable-next-line",
                )
                ruleId !in ruleList(existing) -> doc.insertString(doc.getLineEndOffset(prevLine), ", $ruleId")
            }
            return
        }
    }
    val directive = if (ruleId != null) "// eslint-disable-next-line $ruleId" else "// eslint-disable-next-line"
    doc.insertString(doc.getLineStartOffset(line), "$indent$directive\n")
}

/**
 * Suppresses the whole file. [ruleId] == null suppresses all rules (`/* eslint-disable */`),
 * otherwise only that rule is added to the top-of-file directive.
 */
internal fun suppressForFile(doc: Document, ruleId: String?) {
    val insertAt = afterShebang(doc)
    if (insertAt < doc.textLength) {
        val line = doc.getLineNumber(insertAt)
        val m = FILE_COMMENT.matchEntire(doc.lineText(line))
        if (m != null) {
            val existing = ruleList(m.groupValues[1])
            if (existing.isEmpty()) return // already disables everything
            val replacement = when {
                ruleId == null -> "/* eslint-disable */"
                ruleId in existing -> return
                else -> "/* eslint-disable ${(existing + ruleId).joinToString(", ")} */"
            }
            doc.replaceString(doc.getLineStartOffset(line), doc.getLineEndOffset(line), replacement)
            return
        }
    }
    val directive = if (ruleId != null) "/* eslint-disable $ruleId */" else "/* eslint-disable */"
    doc.insertString(insertAt, "$directive\n")
}

/** Offset of the first line after an optional `#!` shebang line. */
internal fun afterShebang(doc: Document): Int {
    if (doc.textLength == 0 || !doc.charsSequence.startsWith("#!")) return 0
    return minOf(doc.getLineEndOffset(0) + 1, doc.textLength)
}

/** Stand-alone quick fix, used as the main entry for problems that have no autofix. */
internal class SuppressForLineFix(private val ruleId: String?, private val offset: Int) :
    IntentionAction, Iconable {
    override fun getIcon(flags: Int): Icon = BunIcons.Bun
    override fun getText(): String = lineText(ruleId)
    override fun getFamilyName(): String = "Bun lint: suppress problem"
    override fun isAvailable(project: Project, editor: Editor?, file: PsiFile?): Boolean = editor != null
    override fun startInWriteAction(): Boolean = true
    override fun invoke(project: Project, editor: Editor?, file: PsiFile?) {
        editor?.document?.let { suppressForLine(it, ruleId, offset) }
    }
}

/**
 * Entry of the quick fix's submenu. WebStorm shows [SuppressIntentionAction]s returned by a
 * [SuppressableProblemGroup] as the options of the problem's quick fix; this is the same
 * mechanism its built-in ESLint integration uses.
 */
internal class BunSuppressAction(
    private val ruleId: String?,
    private val offset: Int,
    private val forFile: Boolean,
    private val separatorAbove: Boolean = false,
) : SuppressIntentionAction(), CustomizableIntentionAction, Iconable {
    override fun getIcon(flags: Int): Icon = BunIcons.Bun

    // CustomizableIntentionAction: lets the popup draw a divider above this entry.
    override fun hasSeparatorAbove(): Boolean = separatorAbove
    override fun isShowSubmenu(): Boolean = false
    override fun isSelectable(): Boolean = true
    override fun isShowIcon(): Boolean = true
    override fun getText(): String = if (forFile) fileText(ruleId) else lineText(ruleId)
    override fun getFamilyName(): String = "Bun lint: suppress problem"
    override fun isAvailable(project: Project, editor: Editor?, element: PsiElement): Boolean = editor != null
    override fun invoke(project: Project, editor: Editor?, element: PsiElement) {
        val doc = editor?.document ?: return
        if (forFile) suppressForFile(doc, ruleId) else suppressForLine(doc, ruleId, offset)
    }
}

/**
 * Attached to a bun lint highlight. [withLineForRule] is false when the stand-alone
 * "current line" fix already is the main entry (problems without an autofix).
 */
internal class BunProblemGroup(
    private val ruleId: String,
    offset: Int,
    withLineForRule: Boolean,
) : SuppressableProblemGroup {
    private val actions: Array<SuppressIntentionAction> = listOfNotNull(
        if (withLineForRule) BunSuppressAction(ruleId, offset, forFile = false) else null,
        BunSuppressAction(ruleId, offset, forFile = true),
        // Divider between the rule-specific entries and the "all rules" entries.
        BunSuppressAction(null, offset, forFile = false, separatorAbove = true),
        BunSuppressAction(null, offset, forFile = true),
    ).toTypedArray()

    override fun getProblemName(): String = ruleId
    override fun getSuppressActions(element: PsiElement?): Array<SuppressIntentionAction> = actions
}
