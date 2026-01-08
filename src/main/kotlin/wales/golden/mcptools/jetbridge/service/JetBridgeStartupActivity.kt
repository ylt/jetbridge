package wales.golden.mcptools.jetbridge.service

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import wales.golden.mcptools.jetbridge.util.PortRegistry

/**
 * Startup activity that runs when a project opens.
 *
 * Auto-starts the LSP server if enabled in settings.
 * Also cleans up stale port registry files.
 */
class JetBridgeStartupActivity : ProjectActivity {

    companion object {
        private val LOG = Logger.getInstance(JetBridgeStartupActivity::class.java)
    }

    override suspend fun execute(project: Project) {
        LOG.info("JetBridge startup activity running for project '${project.name}'")

        // Clean up stale port registry files from crashed processes
        try {
            PortRegistry.cleanupStale()
        } catch (e: Exception) {
            LOG.warn("Failed to clean up stale port registry files", e)
        }

        // Auto-start server if enabled
        val settings = JetBridgeSettingsService.getInstance()
        if (settings.autoStart) {
            LOG.info("Auto-starting JetBridge server for project '${project.name}'")
            JetBridgeProjectService.getInstance(project).startServer()
        }
    }
}
