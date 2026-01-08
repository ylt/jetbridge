package wales.golden.mcptools.jetbridge.handlers

import com.google.gson.JsonObject
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.psi.*
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import org.eclipse.lsp4j.*
import wales.golden.mcptools.jetbridge.util.PositionConverter
import wales.golden.mcptools.jetbridge.util.ReadActionExecutor
import wales.golden.mcptools.jetbridge.util.UriConverter
import java.util.concurrent.CompletableFuture

/**
 * Handles call hierarchy requests:
 * - textDocument/prepareCallHierarchy
 * - callHierarchy/incomingCalls
 * - callHierarchy/outgoingCalls
 *
 * Language-agnostic implementation using generic PSI APIs.
 * Works with Java, Kotlin, Ruby, Python, JavaScript, etc.
 */
class CallHierarchyHandler(private val project: Project) {

    companion object {
        private val LOG = Logger.getInstance(CallHierarchyHandler::class.java)
        private const val MAX_RESULTS = 100

        // Common function/method indicators in class names
        private val CALLABLE_INDICATORS = listOf(
            "Method", "Function", "Def", "Proc", "Lambda", "Callable"
        )
    }

    /**
     * Prepare call hierarchy - find the method/function at the given position.
     */
    fun prepare(params: CallHierarchyPrepareParams): CompletableFuture<List<CallHierarchyItem>> {
        return ReadActionExecutor.nonBlockingReadAction(project) {
            try {
                val fileUri = params.textDocument.uri
                val position = params.position

                val virtualFile = UriConverter.uriToVirtualFile(fileUri)
                if (virtualFile == null) {
                    LOG.debug("File not found: $fileUri")
                    return@nonBlockingReadAction emptyList()
                }

                val psiFile = PsiManager.getInstance(project).findFile(virtualFile)
                if (psiFile == null) {
                    LOG.debug("PSI file not found: $fileUri")
                    return@nonBlockingReadAction emptyList()
                }

                val document = PsiDocumentManager.getInstance(project).getDocument(psiFile)
                if (document == null) {
                    LOG.debug("Document not found: $fileUri")
                    return@nonBlockingReadAction emptyList()
                }

                val offset = PositionConverter.lspPositionToOffset(position, document)
                val element = psiFile.findElementAt(offset)

                // Find the containing callable (language-agnostic)
                val callable = findContainingCallable(element)
                if (callable == null) {
                    LOG.debug("No method/function found at offset $offset")
                    return@nonBlockingReadAction emptyList()
                }

                LOG.debug("Found callable: ${callable.javaClass.simpleName} - ${(callable as? PsiNamedElement)?.name}")

                val item = createCallHierarchyItem(callable, fileUri)
                if (item != null) {
                    listOf(item)
                } else {
                    emptyList()
                }
            } catch (e: Exception) {
                LOG.warn("Error preparing call hierarchy", e)
                emptyList()
            }
        }
    }

    /**
     * Find incoming calls (callers) to the method/function.
     * Uses ReferencesSearch which is language-agnostic.
     */
    fun incomingCalls(params: CallHierarchyIncomingCallsParams): CompletableFuture<List<CallHierarchyIncomingCall>> {
        return ReadActionExecutor.nonBlockingReadAction(project) {
            try {
                val item = params.item
                val callable = resolveCallableFromItem(item)
                if (callable == null) {
                    LOG.debug("Could not resolve callable from item: ${item.name}")
                    return@nonBlockingReadAction emptyList()
                }

                val results = mutableListOf<CallHierarchyIncomingCall>()
                val searchScope = GlobalSearchScope.projectScope(project)
                val seen = mutableSetOf<PsiElement>()

                var count = 0
                for (reference in ReferencesSearch.search(callable, searchScope)) {
                    if (count >= MAX_RESULTS) break

                    val refElement = reference.element
                    val containingCallable = findContainingCallable(refElement)

                    if (containingCallable != null &&
                        containingCallable != callable &&
                        containingCallable !in seen) {
                        seen.add(containingCallable)
                        val callerItem = createCallHierarchyItem(containingCallable, null)
                        if (callerItem != null) {
                            val callRange = PositionConverter.psiElementToRange(refElement, refElement.containingFile)
                            results.add(CallHierarchyIncomingCall().apply {
                                from = callerItem
                                fromRanges = listOf(callRange)
                            })
                            count++
                        }
                    }
                }

                LOG.debug("Found ${results.size} incoming calls to ${item.name}")
                results
            } catch (e: Exception) {
                LOG.warn("Error finding incoming calls", e)
                emptyList()
            }
        }
    }

    /**
     * Find outgoing calls (callees) from the method/function.
     * Walks all descendants and finds references that resolve to callables.
     */
    fun outgoingCalls(params: CallHierarchyOutgoingCallsParams): CompletableFuture<List<CallHierarchyOutgoingCall>> {
        return ReadActionExecutor.nonBlockingReadAction(project) {
            try {
                val item = params.item
                val callable = resolveCallableFromItem(item)
                if (callable == null) {
                    LOG.debug("Could not resolve callable from item: ${item.name}")
                    return@nonBlockingReadAction emptyList()
                }

                val results = mutableListOf<CallHierarchyOutgoingCall>()
                val seen = mutableSetOf<PsiElement>()

                // Walk all descendants and find references
                callable.accept(object : PsiRecursiveElementWalkingVisitor() {
                    override fun visitElement(element: PsiElement) {
                        if (results.size >= MAX_RESULTS) return

                        // Check if this element has references that resolve to callables
                        for (reference in element.references) {
                            val resolved = reference.resolve()
                            if (resolved != null &&
                                isCallable(resolved) &&
                                resolved != callable &&
                                resolved !in seen) {
                                seen.add(resolved)
                                val calleeItem = createCallHierarchyItem(resolved, null)
                                if (calleeItem != null) {
                                    val callRange = PositionConverter.psiElementToRange(
                                        element,
                                        element.containingFile
                                    )
                                    results.add(CallHierarchyOutgoingCall().apply {
                                        to = calleeItem
                                        fromRanges = listOf(callRange)
                                    })
                                }
                            }
                        }

                        super.visitElement(element)
                    }
                })

                LOG.debug("Found ${results.size} outgoing calls from ${item.name}")
                results
            } catch (e: Exception) {
                LOG.warn("Error finding outgoing calls", e)
                emptyList()
            }
        }
    }

    /**
     * Find the containing callable element for a given element.
     * Language-agnostic: looks for PsiNameIdentifierOwner elements that appear to be functions/methods.
     */
    private fun findContainingCallable(element: PsiElement?): PsiElement? {
        if (element == null) return null

        var current: PsiElement? = element
        while (current != null) {
            if (current is PsiNameIdentifierOwner && isCallable(current)) {
                return current
            }
            current = current.parent
        }
        return null
    }

    /**
     * Check if an element is a callable (method, function, etc.)
     * Uses heuristics based on class name to be language-agnostic.
     */
    private fun isCallable(element: PsiElement): Boolean {
        if (element !is PsiNameIdentifierOwner) return false

        val className = element.javaClass.simpleName
        return CALLABLE_INDICATORS.any { indicator ->
            className.contains(indicator, ignoreCase = true)
        }
    }

    /**
     * Create a CallHierarchyItem from a callable element.
     */
    private fun createCallHierarchyItem(callable: PsiElement, providedUri: String?): CallHierarchyItem? {
        if (callable !is PsiNameIdentifierOwner) return null

        val containingFile = callable.containingFile ?: return null
        val virtualFile = containingFile.virtualFile ?: return null
        val name = callable.name ?: return null
        val nameElement = callable.nameIdentifier ?: return null

        val uri = providedUri ?: UriConverter.virtualFileToUri(virtualFile)

        return CallHierarchyItem().apply {
            this.name = name
            kind = SymbolKind.Method
            this.uri = uri
            range = PositionConverter.psiElementToRange(callable, containingFile)
            selectionRange = PositionConverter.psiElementToRange(nameElement, containingFile)

            // Store location info for resolving later
            data = JsonObject().apply {
                addProperty("uri", uri)
                addProperty("line", selectionRange.start.line)
                addProperty("character", selectionRange.start.character)
            }

            // Try to get containing class/module name as detail
            detail = findContainerName(callable)
        }
    }

    /**
     * Find the name of the containing class/module/object for a callable.
     */
    private fun findContainerName(element: PsiElement): String? {
        var current: PsiElement? = element.parent
        while (current != null) {
            if (current is PsiNameIdentifierOwner && current.name != null) {
                val className = current.javaClass.simpleName
                // Check if it's a class/module/object container
                if (className.contains("Class", ignoreCase = true) ||
                    className.contains("Module", ignoreCase = true) ||
                    className.contains("Object", ignoreCase = true) ||
                    className.contains("Interface", ignoreCase = true)) {
                    return current.name
                }
            }
            current = current.parent
        }
        return null
    }

    /**
     * Resolve a callable element from a CallHierarchyItem using stored position data.
     */
    private fun resolveCallableFromItem(item: CallHierarchyItem): PsiElement? {
        try {
            val data = item.data as? JsonObject ?: return null
            val uri = data.get("uri")?.asString ?: return null
            val line = data.get("line")?.asInt ?: return null
            val character = data.get("character")?.asInt ?: return null

            val virtualFile = UriConverter.uriToVirtualFile(uri) ?: return null
            val psiFile = PsiManager.getInstance(project).findFile(virtualFile) ?: return null
            val document = PsiDocumentManager.getInstance(project).getDocument(psiFile) ?: return null

            val position = Position(line, character)
            val offset = PositionConverter.lspPositionToOffset(position, document)
            val element = psiFile.findElementAt(offset)

            return findContainingCallable(element)
        } catch (e: Exception) {
            LOG.debug("Error resolving callable from item: ${e.message}")
            return null
        }
    }
}
