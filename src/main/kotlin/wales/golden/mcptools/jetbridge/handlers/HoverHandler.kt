package wales.golden.mcptools.jetbridge.handlers

import com.intellij.lang.documentation.DocumentationProvider
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.util.PsiTreeUtil
import org.eclipse.lsp4j.Hover
import org.eclipse.lsp4j.HoverParams
import org.eclipse.lsp4j.MarkupContent
import org.eclipse.lsp4j.MarkupKind
import wales.golden.mcptools.jetbridge.util.PositionConverter
import wales.golden.mcptools.jetbridge.util.ReadActionExecutor
import wales.golden.mcptools.jetbridge.util.UriConverter
import java.util.concurrent.CompletableFuture

/**
 * Handles textDocument/hover requests.
 *
 * Returns hover information (documentation, type info) for the symbol at a position.
 */
class HoverHandler(private val project: Project) {

    companion object {
        private val LOG = Logger.getInstance(HoverHandler::class.java)
    }

    fun handle(params: HoverParams): CompletableFuture<Hover?> {
        return ReadActionExecutor.asyncSmartReadAction(project) {
            try {
                val fileUri = params.textDocument.uri
                val position = params.position

                val virtualFile = UriConverter.uriToVirtualFile(fileUri)
                if (virtualFile == null) {
                    LOG.debug("File not found: $fileUri")
                    return@asyncSmartReadAction null
                }

                val psiFile = PsiManager.getInstance(project).findFile(virtualFile)
                if (psiFile == null) {
                    LOG.debug("PSI file not found for: $fileUri")
                    return@asyncSmartReadAction null
                }

                val document = PsiDocumentManager.getInstance(project).getDocument(psiFile)
                if (document == null) {
                    LOG.debug("Document not found for: $fileUri")
                    return@asyncSmartReadAction null
                }

                val offset = PositionConverter.lspPositionToOffset(position, document)
                val element = psiFile.findElementAt(offset)
                if (element == null) {
                    LOG.debug("No element at offset $offset")
                    return@asyncSmartReadAction null
                }

                // Find the reference at this position and resolve it
                val reference = psiFile.findReferenceAt(offset)
                val targetElement = reference?.resolve() ?: findNamedParent(element)

                if (targetElement == null) {
                    LOG.debug("No target element found")
                    return@asyncSmartReadAction null
                }

                val hoverContent = buildHoverContent(targetElement, element)
                if (hoverContent != null) {
                    Hover().apply {
                        contents = org.eclipse.lsp4j.jsonrpc.messages.Either.forRight(
                            MarkupContent().apply {
                                kind = MarkupKind.MARKDOWN
                                value = hoverContent
                            }
                        )
                    }
                } else {
                    null
                }
            } catch (e: Exception) {
                LOG.warn("Error handling hover request", e)
                null
            }
        }
    }

    private fun buildHoverContent(element: PsiElement, originalElement: PsiElement): String? {
        val parts = mutableListOf<String>()

        // Try to get documentation from DocumentationProvider
        try {
            val providers = com.intellij.lang.LanguageDocumentation.INSTANCE.allForLanguage(element.language)

            for (provider in providers) {
                // Get quick navigate info (type signature, etc.)
                val quickInfo = provider.getQuickNavigateInfo(element, originalElement)
                if (quickInfo != null) {
                    parts.add("```\n${stripHtml(quickInfo)}\n```")
                }

                // Get full documentation
                val documentation = provider.generateDoc(element, originalElement)
                if (documentation != null) {
                    parts.add(htmlToMarkdown(documentation))
                }

                if (parts.isNotEmpty()) break
            }
        } catch (e: Exception) {
            LOG.debug("Error getting documentation: ${e.message}")
        }

        // Fallback: provide basic element info
        if (parts.isEmpty()) {
            val namedElement = element as? PsiNamedElement
            if (namedElement != null && namedElement.name != null) {
                parts.add("**${namedElement.name}**")

                // Add containing file info
                val containingFile = element.containingFile
                if (containingFile != null) {
                    parts.add("_${containingFile.name}_")
                }
            } else {
                // Just show the element type
                val elementType = element.node?.elementType?.toString() ?: element.javaClass.simpleName
                parts.add("_${elementType}_")
            }
        }

        return parts.takeIf { it.isNotEmpty() }?.joinToString("\n\n")
    }

    private fun findNamedParent(element: PsiElement): PsiNamedElement? {
        var current: PsiElement? = element
        while (current != null) {
            if (current is PsiNamedElement && current.name != null) {
                return current
            }
            current = current.parent
        }
        return null
    }

    private fun stripHtml(html: String): String {
        return html
            .replace(Regex("<br\\s*/?>"), "\n")
            .replace(Regex("<[^>]+>"), "")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
            .replace("&nbsp;", " ")
            .replace("&quot;", "\"")
            .trim()
    }

    private fun htmlToMarkdown(html: String): String {
        return html
            .replace(Regex("<br\\s*/?>"), "\n")
            .replace(Regex("<b>(.*?)</b>"), "**$1**")
            .replace(Regex("<strong>(.*?)</strong>"), "**$1**")
            .replace(Regex("<i>(.*?)</i>"), "_$1_")
            .replace(Regex("<em>(.*?)</em>"), "_$1_")
            .replace(Regex("<code>(.*?)</code>"), "`$1`")
            .replace(Regex("<pre>(.*?)</pre>", RegexOption.DOT_MATCHES_ALL), "```\n$1\n```")
            .replace(Regex("<p>(.*?)</p>", RegexOption.DOT_MATCHES_ALL), "$1\n\n")
            .replace(Regex("<[^>]+>"), "")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
            .replace("&nbsp;", " ")
            .replace("&quot;", "\"")
            .trim()
    }
}
