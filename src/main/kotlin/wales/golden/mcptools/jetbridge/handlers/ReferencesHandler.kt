package wales.golden.mcptools.jetbridge.handlers

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.psi.*
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import org.eclipse.lsp4j.*
import wales.golden.mcptools.jetbridge.util.PositionConverter
import wales.golden.mcptools.jetbridge.util.ReadActionExecutor
import wales.golden.mcptools.jetbridge.util.UriConverter
import java.util.concurrent.CompletableFuture

/**
 * Handles textDocument/references requests.
 *
 * Finds all references to the symbol at the given position.
 */
class ReferencesHandler(private val project: Project) {

    companion object {
        private val LOG = Logger.getInstance(ReferencesHandler::class.java)
        private const val MAX_RESULTS = 1000
    }

    fun handle(params: ReferenceParams): CompletableFuture<List<Location>> {
        return ReadActionExecutor.asyncSmartReadAction(project) {
            try {
                val fileUri = params.textDocument.uri
                val position = params.position
                val includeDeclaration = params.context?.isIncludeDeclaration ?: false

                val virtualFile = UriConverter.uriToVirtualFile(fileUri)
                if (virtualFile == null) {
                    LOG.debug("File not found: $fileUri")
                    return@asyncSmartReadAction emptyList()
                }

                val psiFile = PsiManager.getInstance(project).findFile(virtualFile)
                if (psiFile == null) {
                    LOG.debug("PSI file not found for: $fileUri")
                    return@asyncSmartReadAction emptyList()
                }

                val document = PsiDocumentManager.getInstance(project).getDocument(psiFile)
                if (document == null) {
                    LOG.debug("Document not found for: $fileUri")
                    return@asyncSmartReadAction emptyList()
                }

                val offset = PositionConverter.lspPositionToOffset(position, document)

                // Find the target element (what we're finding references to)
                val element = psiFile.findElementAt(offset)
                val reference = psiFile.findReferenceAt(offset)

                val targetElement = reference?.resolve() ?: findNamedParent(element)

                if (targetElement == null) {
                    LOG.debug("No target element found at offset $offset")
                    return@asyncSmartReadAction emptyList()
                }

                val locations = mutableListOf<Location>()

                // Optionally include the declaration itself
                if (includeDeclaration) {
                    createLocationForElement(targetElement)?.let { locations.add(it) }
                }

                // Use ReferencesSearch to find all references
                val searchScope = GlobalSearchScope.projectScope(project)
                val references = ReferencesSearch.search(targetElement, searchScope).findAll()

                var count = 0
                for (ref in references) {
                    if (count >= MAX_RESULTS) {
                        LOG.info("References search truncated at $MAX_RESULTS results")
                        break
                    }

                    val refElement = ref.element
                    val location = createLocationForElement(refElement)
                    if (location != null) {
                        locations.add(location)
                        count++
                    }
                }

                LOG.debug("Found ${locations.size} references")
                locations
            } catch (e: Exception) {
                LOG.warn("Error handling references request", e)
                emptyList()
            }
        }
    }

    private fun createLocationForElement(element: PsiElement): Location? {
        val containingFile = element.containingFile ?: return null
        val virtualFile = containingFile.virtualFile ?: return null

        return Location().apply {
            uri = UriConverter.virtualFileToUri(virtualFile)
            range = PositionConverter.psiElementToRange(element, containingFile)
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
