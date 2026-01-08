package wales.golden.mcptools.jetbridge.server

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import org.eclipse.lsp4j.*
import org.eclipse.lsp4j.jsonrpc.messages.Either
import org.eclipse.lsp4j.services.*
import java.util.concurrent.CompletableFuture

/**
 * Main LSP server implementation.
 *
 * Implements the LanguageServer interface from LSP4J.
 * Delegates to TextDocumentService and WorkspaceService for specific methods.
 */
class JetBridgeLspServer(
    private val project: Project
) : LanguageServer, LanguageClientAware {

    companion object {
        private val LOG = Logger.getInstance(JetBridgeLspServer::class.java)
    }

    private var client: LanguageClient? = null
    private val textDocumentService = JetBridgeTextDocumentService(project)
    private val workspaceService = JetBridgeWorkspaceService(project)

    override fun connect(client: LanguageClient) {
        this.client = client
        LOG.info("LSP client connected for project '${project.name}'")
    }

    override fun initialize(params: InitializeParams): CompletableFuture<InitializeResult> {
        LOG.info("Initializing LSP server for project '${project.name}'")

        val capabilities = ServerCapabilities().apply {
            // Text document sync - we don't track changes, read fresh each time
            textDocumentSync = Either.forLeft(TextDocumentSyncKind.None)

            // Hover support
            hoverProvider = Either.forLeft(true)

            // Go to definition
            definitionProvider = Either.forLeft(true)

            // Find references
            referencesProvider = Either.forLeft(true)

            // Go to implementation
            implementationProvider = Either.forLeft(true)

            // Document symbols (outline)
            documentSymbolProvider = Either.forLeft(true)

            // Workspace symbols (global search)
            workspaceSymbolProvider = Either.forLeft(true)

            // Call hierarchy
            callHierarchyProvider = Either.forLeft(true)
        }

        val serverInfo = ServerInfo("JetBridge", "1.0.0")

        return CompletableFuture.completedFuture(InitializeResult(capabilities, serverInfo))
    }

    override fun initialized(params: InitializedParams) {
        LOG.info("LSP server initialized for project '${project.name}'")
    }

    override fun shutdown(): CompletableFuture<Any> {
        LOG.info("LSP server shutting down for project '${project.name}'")
        return CompletableFuture.completedFuture(null)
    }

    override fun exit() {
        LOG.info("LSP server exiting for project '${project.name}'")
    }

    override fun getTextDocumentService(): TextDocumentService = textDocumentService

    override fun getWorkspaceService(): WorkspaceService = workspaceService

    /**
     * Get the connected client (for sending notifications).
     */
    fun getClient(): LanguageClient? = client
}
