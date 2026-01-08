package wales.golden.mcptools.jetbridge.handlers

import com.intellij.ide.util.gotoByName.GotoClassModel2
import com.intellij.ide.util.gotoByName.GotoSymbolModel2
import com.intellij.navigation.NavigationItem
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.search.GlobalSearchScope
import org.eclipse.lsp4j.*
import org.eclipse.lsp4j.jsonrpc.messages.Either
import wales.golden.mcptools.jetbridge.util.PositionConverter
import wales.golden.mcptools.jetbridge.util.ReadActionExecutor
import wales.golden.mcptools.jetbridge.util.UriConverter
import java.util.concurrent.CompletableFuture

/**
 * Handles workspace/symbol requests.
 *
 * Searches for symbols across the entire workspace/project.
 */
class WorkspaceSymbolHandler(private val project: Project) {

    companion object {
        private val LOG = Logger.getInstance(WorkspaceSymbolHandler::class.java)
        private const val MAX_RESULTS = 10000
    }

    fun handle(params: WorkspaceSymbolParams): CompletableFuture<Either<List<SymbolInformation>, List<WorkspaceSymbol>>> {
        return ReadActionExecutor.asyncSmartReadAction(project) {
            try {
                val query = params.query
                LOG.info("Workspace symbol search for: '$query'")

                val symbols = searchSymbols(query)
                LOG.info("Found ${symbols.size} symbols for '$query'")
                Either.forLeft(symbols)
            } catch (e: Exception) {
                LOG.warn("Error handling workspace/symbol request", e)
                Either.forLeft(emptyList())
            }
        }
    }

    private fun searchSymbols(query: String): List<SymbolInformation> {
        val symbols = mutableListOf<SymbolInformation>()
        val seen = mutableSetOf<String>() // Avoid duplicates

        try {
            val projectScope = GlobalSearchScope.projectScope(project)

            // Search classes - single pass: check match, get elements, filter by scope, create symbol
            val classModel = GotoClassModel2(project)
            val classNames = classModel.getNames(false)

            for (className in classNames) {
                if (symbols.size >= MAX_RESULTS) break
                if (!matchesQuery(className, query)) continue
                if (className == "Companion") continue

                try {
                    val elements = classModel.getElementsByName(className, false, className)
                    for (element in elements) {
                        if (symbols.size >= MAX_RESULTS) break
                        createSymbolFromElement(element, className, SymbolKind.Class, seen, projectScope)?.let {
                            symbols.add(it)
                        }
                    }
                } catch (e: Exception) {
                    // Skip
                }
            }
            LOG.info("Found ${symbols.size} class symbols")

            // Search methods/functions - single pass
            if (symbols.size < MAX_RESULTS) {
                val symbolModel = GotoSymbolModel2(project)
                val symbolNames = symbolModel.getNames(false)

                for (symbolName in symbolNames) {
                    if (symbols.size >= MAX_RESULTS) break
                    if (!matchesQuery(symbolName, query)) continue
                    if (seen.any { it.contains(":$symbolName:") }) continue

                    try {
                        val elements = symbolModel.getElementsByName(symbolName, false, symbolName)
                        for (element in elements) {
                            if (symbols.size >= MAX_RESULTS) break
                            createSymbolFromElement(element, symbolName, SymbolKind.Method, seen, projectScope)?.let {
                                symbols.add(it)
                            }
                        }
                    } catch (e: Exception) {
                        // Skip
                    }
                }
            }
            LOG.info("Found ${symbols.size} total symbols")
        } catch (e: Exception) {
            LOG.warn("Error searching symbols: ${e.message}", e)
        }

        return symbols
    }

    private fun createSymbolFromElement(element: Any, name: String, defaultKind: SymbolKind, seen: MutableSet<String>, projectScope: GlobalSearchScope): SymbolInformation? {
        val psiElement = when (element) {
            is PsiElement -> element
            is NavigationItem -> (element as? PsiElement) ?: return null
            else -> return null
        }

        val containingFile = psiElement.containingFile ?: return null
        if (containingFile is PsiFile && containingFile.virtualFile == null) return null
        val virtualFile = containingFile.virtualFile ?: return null

        // Skip library/external files
        if (!projectScope.contains(virtualFile)) {
            return null
        }

        // Dedupe
        val key = "${virtualFile.path}:$name:${defaultKind.value}"
        if (key in seen) return null
        seen.add(key)

        val navElement = (psiElement as? PsiNameIdentifierOwner)?.nameIdentifier ?: psiElement

        return SymbolInformation().apply {
            this.name = name
            this.kind = mapToSymbolKind(psiElement, defaultKind)
            location = Location().apply {
                uri = UriConverter.virtualFileToUri(virtualFile)
                range = PositionConverter.psiElementToRange(navElement, containingFile)
            }
            containerName = containingFile.name
        }
    }

    private fun mapToSymbolKind(element: PsiElement, default: SymbolKind): SymbolKind {
        val className = element.javaClass.simpleName.uppercase()
        return when {
            className.contains("CLASS") -> SymbolKind.Class
            className.contains("INTERFACE") -> SymbolKind.Interface
            className.contains("ENUM") -> SymbolKind.Enum
            className.contains("METHOD") || className.contains("FUNCTION") -> SymbolKind.Method
            className.contains("FIELD") || className.contains("PROPERTY") -> SymbolKind.Field
            else -> default
        }
    }

    private fun matchesQuery(name: String, query: String): Boolean {
        // Empty query matches everything (return all symbols up to MAX_RESULTS)
        if (query.isBlank()) {
            return true
        }

        // Case-insensitive substring match
        if (name.contains(query, ignoreCase = true)) {
            return true
        }

        // CamelCase matching (e.g., "WSH" matches "WorkspaceSymbolHandler")
        if (camelCaseMatch(name, query)) {
            return true
        }

        return false
    }

    private fun camelCaseMatch(name: String, query: String): Boolean {
        if (query.isEmpty()) return true
        if (name.isEmpty()) return false

        // Extract capital letters from name
        val capitals = buildString {
            for (c in name) {
                if (c.isUpperCase()) append(c)
            }
        }

        return capitals.contains(query, ignoreCase = true)
    }
}
