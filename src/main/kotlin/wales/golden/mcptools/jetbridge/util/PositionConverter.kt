package wales.golden.mcptools.jetbridge.util

import com.intellij.openapi.editor.Document
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiDocumentManager
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range

/**
 * Converts between LSP positions and IntelliJ document offsets.
 *
 * LSP uses 0-indexed line and character (UTF-16 code units).
 * IntelliJ uses 0-indexed offset from file start.
 */
object PositionConverter {

    /**
     * Convert LSP Position (0-indexed line, 0-indexed character) to IntelliJ offset.
     * LSP uses UTF-16 code units for character position.
     */
    fun lspPositionToOffset(position: Position, document: Document): Int {
        val lineCount = document.lineCount
        if (lineCount == 0) return 0

        val line = position.line.coerceIn(0, lineCount - 1)
        val lineStartOffset = document.getLineStartOffset(line)
        val lineEndOffset = document.getLineEndOffset(line)
        val lineText = document.getText(TextRange(lineStartOffset, lineEndOffset))

        // LSP character position is in UTF-16 code units
        // IntelliJ uses UTF-16 internally, so direct mapping works for most cases
        val character = position.character.coerceIn(0, lineText.length)

        return lineStartOffset + character
    }

    /**
     * Convert IntelliJ offset to LSP Position.
     */
    fun offsetToLspPosition(offset: Int, document: Document): Position {
        val safeOffset = offset.coerceIn(0, document.textLength)
        val line = document.getLineNumber(safeOffset)
        val lineStartOffset = document.getLineStartOffset(line)
        val character = safeOffset - lineStartOffset

        return Position(line, character)
    }

    /**
     * Convert PsiElement to LSP Range.
     */
    fun psiElementToRange(element: PsiElement, containingFile: PsiFile): Range {
        val project = containingFile.project
        val document = PsiDocumentManager.getInstance(project).getDocument(containingFile)
            ?: return Range(Position(0, 0), Position(0, 0))

        val textRange = element.textRange
        return Range(
            offsetToLspPosition(textRange.startOffset, document),
            offsetToLspPosition(textRange.endOffset, document)
        )
    }

    /**
     * Convert TextRange to LSP Range.
     */
    fun textRangeToLspRange(textRange: TextRange, document: Document): Range {
        return Range(
            offsetToLspPosition(textRange.startOffset, document),
            offsetToLspPosition(textRange.endOffset, document)
        )
    }
}
