package wales.golden.mcptools.jetbridge.handlers

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.psi.*
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.searches.DefinitionsScopedSearch
import org.eclipse.lsp4j.*
import org.eclipse.lsp4j.jsonrpc.messages.Either
import wales.golden.mcptools.jetbridge.util.PositionConverter
import wales.golden.mcptools.jetbridge.util.ReadActionExecutor
import wales.golden.mcptools.jetbridge.util.UriConverter
import java.util.concurrent.CompletableFuture

/**
 * Handles textDocument/implementation requests.
 *
 * Finds implementations of interfaces, abstract classes, or abstract methods.
 * Uses DefinitionsScopedSearch which is language-agnostic - each language plugin
 * (Java, Kotlin, Ruby, Python, etc.) registers its own search executor.
 */
class ImplementationHandler(private val project: Project) {

    companion object {
        private val LOG = Logger.getInstance(ImplementationHandler::class.java)
        private const val MAX_RESULTS = 500
    }

    fun handle(params: ImplementationParams): CompletableFuture<Either<List<Location>, List<LocationLink>>> {
        return ReadActionExecutor.nonBlockingReadAction(project) {
            try {
                val fileUri = params.textDocument.uri
                val position = params.position

                val virtualFile = UriConverter.uriToVirtualFile(fileUri)
                if (virtualFile == null) {
                    LOG.debug("File not found: $fileUri")
                    return@nonBlockingReadAction Either.forLeft(emptyList())
                }

                val psiFile = PsiManager.getInstance(project).findFile(virtualFile)
                if (psiFile == null) {
                    LOG.debug("PSI file not found for: $fileUri")
                    return@nonBlockingReadAction Either.forLeft(emptyList())
                }

                val document = PsiDocumentManager.getInstance(project).getDocument(psiFile)
                if (document == null) {
                    LOG.debug("Document not found for: $fileUri")
                    return@nonBlockingReadAction Either.forLeft(emptyList())
                }

                val offset = PositionConverter.lspPositionToOffset(position, document)

                // Find the target element
                val element = psiFile.findElementAt(offset)
                val reference = psiFile.findReferenceAt(offset)
                val targetElement = reference?.resolve() ?: findNamedParent(element)

                if (targetElement == null) {
                    LOG.debug("No target element found at offset $offset")
                    return@nonBlockingReadAction Either.forLeft(emptyList())
                }

                LOG.debug("Target element: ${targetElement.javaClass.simpleName} - ${(targetElement as? PsiNamedElement)?.name}")

                val implementations = mutableListOf<PsiElement>()
                val searchScope = GlobalSearchScope.projectScope(project)

                // Use DefinitionsScopedSearch - this is the language-agnostic API
                // Each language plugin (Java, Kotlin, Ruby, Python, etc.) registers its own search executor
                try {
                    var count = 0
                    for (impl in DefinitionsScopedSearch.search(targetElement, searchScope)) {
                        if (count >= MAX_RESULTS) break
                        implementations.add(impl)
                        count++
                    }
                    LOG.debug("DefinitionsScopedSearch found ${implementations.size} results for ${targetElement.javaClass.simpleName}")
                } catch (e: Exception) {
                    LOG.warn("DefinitionsScopedSearch failed: ${e.message}", e)
                }

                val locations = implementations.mapNotNull { impl ->
                    createLocationForElement(impl)
                }

                LOG.debug("Found ${locations.size} implementations total")
                Either.forLeft(locations)
            } catch (e: Exception) {
                LOG.warn("Error handling implementation request", e)
                Either.forLeft(emptyList())
            }
        }
    }

    private fun createLocationForElement(element: PsiElement): Location? {
        val containingFile = element.containingFile ?: return null
        val virtualFile = containingFile.virtualFile ?: return null

        val navElement = (element as? PsiNameIdentifierOwner)?.nameIdentifier ?: element

        return Location().apply {
            uri = UriConverter.virtualFileToUri(virtualFile)
            range = PositionConverter.psiElementToRange(navElement, containingFile)
        }
    }

    private fun findNamedParent(element: PsiElement?): PsiNamedElement? {
        var current: PsiElement? = element
        while (current != null) {
            if (current is PsiNamedElement && current.name != null) {
                return current
            }
            current = current.parent
        }
        return null
    }
}
