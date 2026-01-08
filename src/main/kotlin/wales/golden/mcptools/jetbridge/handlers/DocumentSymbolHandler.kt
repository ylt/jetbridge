package wales.golden.mcptools.jetbridge.handlers

import com.intellij.ide.structureView.StructureViewBuilder
import com.intellij.ide.structureView.StructureViewModel
import com.intellij.ide.structureView.StructureViewTreeElement
import com.intellij.ide.structureView.TreeBasedStructureViewBuilder
import com.intellij.lang.LanguageStructureViewBuilder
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
 * Handles textDocument/documentSymbol requests.
 *
 * Returns a hierarchical list of symbols in the document (classes, methods, fields, etc.).
 */
class DocumentSymbolHandler(private val project: Project) {

    companion object {
        private val LOG = Logger.getInstance(DocumentSymbolHandler::class.java)
    }

    fun handle(params: DocumentSymbolParams): CompletableFuture<List<Either<SymbolInformation, DocumentSymbol>>> {
        return ReadActionExecutor.asyncSmartReadAction(project) {
            try {
                val fileUri = params.textDocument.uri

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

                val symbols = extractSymbols(psiFile)
                symbols.map { Either.forRight<SymbolInformation, DocumentSymbol>(it) }
            } catch (e: Exception) {
                LOG.warn("Error handling documentSymbol request", e)
                emptyList()
            }
        }
    }

    private fun extractSymbols(psiFile: PsiFile): List<DocumentSymbol> {
        val symbols = mutableListOf<DocumentSymbol>()

        // Try using StructureViewBuilder for language-aware symbol extraction
        try {
            val builder = LanguageStructureViewBuilder.INSTANCE.getStructureViewBuilder(psiFile)

            if (builder is TreeBasedStructureViewBuilder) {
                val model = builder.createStructureViewModel(null)
                try {
                    val root = model.root
                    extractFromTreeElement(root, psiFile, symbols)
                } finally {
                    if (model is com.intellij.openapi.Disposable) {
                        // Some models need disposal
                    }
                }

                if (symbols.isNotEmpty()) {
                    return symbols
                }
            }
        } catch (e: Exception) {
            LOG.debug("StructureViewBuilder extraction failed: ${e.message}")
        }

        // Fallback: walk PSI tree for PsiNamedElement instances
        extractFromPsiTree(psiFile, symbols)
        return symbols
    }

    private fun extractFromTreeElement(
        element: StructureViewTreeElement,
        psiFile: PsiFile,
        symbols: MutableList<DocumentSymbol>
    ) {
        val psiElement = element.value as? PsiElement ?: return
        val namedElement = psiElement as? PsiNamedElement

        // Skip the file itself as a symbol
        if (psiElement is PsiFile) {
            // Process children directly
            for (child in element.children) {
                if (child is StructureViewTreeElement) {
                    extractFromTreeElement(child, psiFile, symbols)
                }
            }
            return
        }

        if (namedElement != null && namedElement.name != null) {
            val symbol = createDocumentSymbol(namedElement, psiFile)
            if (symbol != null) {
                // Recursively process children
                val childSymbols = mutableListOf<DocumentSymbol>()
                for (child in element.children) {
                    if (child is StructureViewTreeElement) {
                        extractFromTreeElement(child, psiFile, childSymbols)
                    }
                }
                symbol.children = childSymbols
                symbols.add(symbol)
            }
        }
    }

    private fun extractFromPsiTree(psiFile: PsiFile, symbols: MutableList<DocumentSymbol>) {
        psiFile.accept(object : PsiRecursiveElementWalkingVisitor() {
            private val elementStack = mutableListOf<MutableList<DocumentSymbol>>()

            init {
                elementStack.add(symbols)
            }

            override fun visitElement(element: PsiElement) {
                val namedElement = element as? PsiNamedElement

                if (namedElement != null && namedElement.name != null && shouldIncludeElement(element)) {
                    val symbol = createDocumentSymbol(namedElement, psiFile)
                    if (symbol != null) {
                        elementStack.last().add(symbol)

                        // Push new list for children
                        val childSymbols = mutableListOf<DocumentSymbol>()
                        symbol.children = childSymbols
                        elementStack.add(childSymbols)

                        super.visitElement(element)

                        elementStack.removeLast()
                        return
                    }
                }

                super.visitElement(element)
            }
        })
    }

    private fun shouldIncludeElement(element: PsiElement): Boolean {
        // Skip files, directories, and other non-symbol elements
        if (element is PsiFile || element is PsiDirectory) return false

        // Skip whitespace, comments
        if (element is PsiWhiteSpace || element is PsiComment) return false

        return true
    }

    private fun createDocumentSymbol(element: PsiNamedElement, containingFile: PsiFile): DocumentSymbol? {
        val name = element.name ?: return null
        if (name.isBlank()) return null

        val range = PositionConverter.psiElementToRange(element, containingFile)
        val nameIdentifier = (element as? PsiNameIdentifierOwner)?.nameIdentifier ?: element
        val selectionRange = PositionConverter.psiElementToRange(nameIdentifier, containingFile)

        return DocumentSymbol().apply {
            this.name = name
            kind = mapToSymbolKind(element)
            this.range = range
            this.selectionRange = selectionRange
            children = mutableListOf()
        }
    }

    private fun mapToSymbolKind(element: PsiElement): SymbolKind {
        val elementType = element.node?.elementType?.toString() ?: ""
        val className = element.javaClass.simpleName.uppercase()

        return when {
            // Common patterns across languages
            className.contains("CLASS") || elementType.contains("CLASS") -> SymbolKind.Class
            className.contains("INTERFACE") || elementType.contains("INTERFACE") -> SymbolKind.Interface
            className.contains("ENUM") || elementType.contains("ENUM") -> SymbolKind.Enum
            className.contains("MODULE") || elementType.contains("MODULE") -> SymbolKind.Module
            className.contains("STRUCT") || elementType.contains("STRUCT") -> SymbolKind.Struct
            className.contains("METHOD") || elementType.contains("METHOD") -> SymbolKind.Method
            className.contains("FUNCTION") || elementType.contains("FUNCTION") -> SymbolKind.Function
            className.contains("CONSTRUCTOR") || elementType.contains("CONSTRUCTOR") -> SymbolKind.Constructor
            className.contains("FIELD") || elementType.contains("FIELD") -> SymbolKind.Field
            className.contains("PROPERTY") || elementType.contains("PROPERTY") -> SymbolKind.Property
            className.contains("VARIABLE") || elementType.contains("VARIABLE") -> SymbolKind.Variable
            className.contains("CONSTANT") || elementType.contains("CONST") -> SymbolKind.Constant
            className.contains("PARAMETER") || elementType.contains("PARAM") -> SymbolKind.Variable
            className.contains("NAMESPACE") || elementType.contains("NAMESPACE") -> SymbolKind.Namespace
            className.contains("PACKAGE") || elementType.contains("PACKAGE") -> SymbolKind.Package
            className.contains("TYPE") || elementType.contains("TYPE") -> SymbolKind.TypeParameter
            else -> SymbolKind.Variable
        }
    }
}
