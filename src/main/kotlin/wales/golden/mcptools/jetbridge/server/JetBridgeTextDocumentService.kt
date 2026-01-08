package wales.golden.mcptools.jetbridge.server

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import org.eclipse.lsp4j.*
import org.eclipse.lsp4j.jsonrpc.messages.Either
import org.eclipse.lsp4j.services.TextDocumentService
import wales.golden.mcptools.jetbridge.handlers.*
import java.util.concurrent.CompletableFuture

class JetBridgeTextDocumentService(
    private val project: Project
) : TextDocumentService {

    companion object {
        private val LOG = Logger.getInstance(JetBridgeTextDocumentService::class.java)
    }

    private val hoverHandler = HoverHandler(project)
    private val definitionHandler = DefinitionHandler(project)
    private val referencesHandler = ReferencesHandler(project)
    private val implementationHandler = ImplementationHandler(project)
    private val documentSymbolHandler = DocumentSymbolHandler(project)
    private val callHierarchyHandler = CallHierarchyHandler(project)

    override fun hover(params: HoverParams): CompletableFuture<Hover?> {
        LOG.debug("hover: ${params.textDocument.uri} at ${params.position}")
        return hoverHandler.handle(params)
    }

    override fun definition(params: DefinitionParams): CompletableFuture<Either<List<Location>, List<LocationLink>>> {
        LOG.debug("definition: ${params.textDocument.uri} at ${params.position}")
        return definitionHandler.handle(params)
    }

    override fun references(params: ReferenceParams): CompletableFuture<List<Location>> {
        LOG.debug("references: ${params.textDocument.uri} at ${params.position}")
        return referencesHandler.handle(params)
    }

    override fun implementation(params: ImplementationParams): CompletableFuture<Either<List<Location>, List<LocationLink>>> {
        LOG.debug("implementation: ${params.textDocument.uri} at ${params.position}")
        return implementationHandler.handle(params)
    }

    override fun documentSymbol(params: DocumentSymbolParams): CompletableFuture<List<Either<SymbolInformation, DocumentSymbol>>> {
        LOG.debug("documentSymbol: ${params.textDocument.uri}")
        return documentSymbolHandler.handle(params)
    }

    override fun didOpen(params: DidOpenTextDocumentParams) {
    }

    override fun didChange(params: DidChangeTextDocumentParams) {
    }

    override fun didClose(params: DidCloseTextDocumentParams) {
    }

    override fun didSave(params: DidSaveTextDocumentParams) {
    }

    override fun prepareCallHierarchy(params: CallHierarchyPrepareParams): CompletableFuture<List<CallHierarchyItem>> {
        LOG.debug("prepareCallHierarchy: ${params.textDocument.uri} at ${params.position}")
        return callHierarchyHandler.prepare(params)
    }

    override fun callHierarchyIncomingCalls(params: CallHierarchyIncomingCallsParams): CompletableFuture<List<CallHierarchyIncomingCall>> {
        LOG.debug("callHierarchyIncomingCalls: ${params.item.name}")
        return callHierarchyHandler.incomingCalls(params)
    }

    override fun callHierarchyOutgoingCalls(params: CallHierarchyOutgoingCallsParams): CompletableFuture<List<CallHierarchyOutgoingCall>> {
        LOG.debug("callHierarchyOutgoingCalls: ${params.item.name}")
        return callHierarchyHandler.outgoingCalls(params)
    }
}
