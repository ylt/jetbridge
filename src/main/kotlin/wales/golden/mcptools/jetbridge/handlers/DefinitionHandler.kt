package wales.golden.mcptools.jetbridge.handlers

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.psi.*
import org.eclipse.lsp4j.*
import org.eclipse.lsp4j.jsonrpc.messages.Either
import wales.golden.mcptools.jetbridge.util.PositionConverter
import wales.golden.mcptools.jetbridge.util.ReadActionExecutor
import wales.golden.mcptools.jetbridge.util.UriConverter
import java.util.concurrent.CompletableFuture

/**
 * Handles textDocument/definition requests.
 *
 * Navigates to the definition of the symbol at the given position.
 */
class DefinitionHandler(private val project: Project) {

    companion object {
        private val LOG = Logger.getInstance(DefinitionHandler::class.java)
    }

    fun handle(params: DefinitionParams): CompletableFuture<Either<List<Location>, List<LocationLink>>> {
        return ReadActionExecutor.asyncSmartReadAction(project) {
            try {
                val fileUri = params.textDocument.uri
                val position = params.position

                val virtualFile = UriConverter.uriToVirtualFile(fileUri)
                if (virtualFile == null) {
                    LOG.debug("File not found: $fileUri")
                    return@asyncSmartReadAction Either.forLeft(emptyList())
                }

                val psiFile = PsiManager.getInstance(project).findFile(virtualFile)
                if (psiFile == null) {
                    LOG.debug("PSI file not found for: $fileUri")
                    return@asyncSmartReadAction Either.forLeft(emptyList())
                }

                val document = PsiDocumentManager.getInstance(project).getDocument(psiFile)
                if (document == null) {
                    LOG.debug("Document not found for: $fileUri")
                    return@asyncSmartReadAction Either.forLeft(emptyList())
                }

                val offset = PositionConverter.lspPositionToOffset(position, document)

                val targets = mutableListOf<PsiElement>()

                // Find reference at position
                val reference = psiFile.findReferenceAt(offset)

                if (reference != null) {
                    // Handle poly-variant references (multiple possible targets)
                    if (reference is PsiPolyVariantReference) {
                        val results = reference.multiResolve(false)
                        targets.addAll(results.mapNotNull { it.element })
                    } else {
                        reference.resolve()?.let { targets.add(it) }
                    }
                }

                // If no reference found, try to find a named element at the position
                if (targets.isEmpty()) {
                    val element = psiFile.findElementAt(offset)
                    val namedElement = findNamedParent(element)
                    if (namedElement != null) {
                        targets.add(namedElement)
                    }
                }

                val locations = targets.mapNotNull { target ->
                    createLocationForElement(target)
                }

                Either.forLeft(locations)
            } catch (e: Exception) {
                LOG.warn("Error handling definition request", e)
                Either.forLeft(emptyList())
            }
        }
    }

    private fun createLocationForElement(element: PsiElement): Location? {
        val containingFile = element.containingFile ?: return null
        val virtualFile = containingFile.virtualFile ?: return null

        // Get the navigation element (e.g., the name identifier)
        val navElement = (element as? PsiNameIdentifierOwner)?.nameIdentifier ?: element

        return Location().apply {
            uri = UriConverter.virtualFileToUri(virtualFile)
            range = PositionConverter.psiElementToRange(navElement, containingFile)
        }
    }

    private fun findNamedParent(element: PsiElement?): PsiNamedElement? {
        var current: PsiElement? = element
        while (current != null && current !is PsiFile) {
            if (current is PsiNamedElement && current.name != null) {
                return current
            }
            current = current.parent
        }
        return null
    }
}
