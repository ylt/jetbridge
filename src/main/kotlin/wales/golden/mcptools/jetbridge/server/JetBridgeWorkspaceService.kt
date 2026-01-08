package wales.golden.mcptools.jetbridge.server

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import org.eclipse.lsp4j.*
import org.eclipse.lsp4j.jsonrpc.messages.Either
import org.eclipse.lsp4j.services.WorkspaceService
import wales.golden.mcptools.jetbridge.handlers.WorkspaceSymbolHandler
import java.util.concurrent.CompletableFuture

class JetBridgeWorkspaceService(
    private val project: Project
) : WorkspaceService {

    companion object {
        private val LOG = Logger.getInstance(JetBridgeWorkspaceService::class.java)
    }

    private val workspaceSymbolHandler = WorkspaceSymbolHandler(project)

    override fun symbol(params: WorkspaceSymbolParams): CompletableFuture<Either<List<SymbolInformation>, List<WorkspaceSymbol>>> {
        LOG.debug("workspace/symbol: query='${params.query}'")
        return workspaceSymbolHandler.handle(params)
    }

    override fun didChangeConfiguration(params: DidChangeConfigurationParams) {
    }

    override fun didChangeWatchedFiles(params: DidChangeWatchedFilesParams) {
    }
}
