package wales.golden.mcptools.jetbridge.service

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import wales.golden.mcptools.jetbridge.server.JetBridgeServerLauncher
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Project-level service that manages the LSP server lifecycle.
 *
 * One instance per project. Starts server on project open (if auto-start enabled),
 * stops on project close.
 */
@Service(Service.Level.PROJECT)
class JetBridgeProjectService(
    private val project: Project
) : Disposable {

    companion object {
        private val LOG = Logger.getInstance(JetBridgeProjectService::class.java)

        fun getInstance(project: Project): JetBridgeProjectService =
            project.getService(JetBridgeProjectService::class.java)
    }

    private var serverLauncher: JetBridgeServerLauncher? = null
    private val serverLock = ReentrantLock()

    /**
     * Start the LSP server for this project.
     * Finds an available port and starts listening.
     */
    fun startServer() {
        serverLock.withLock {
            if (serverLauncher != null) {
                LOG.info("Server already running for project '${project.name}'")
                return
            }

            try {
                val port = JetBridgeServerLauncher.findAvailablePort()
                serverLauncher = JetBridgeServerLauncher(project, port).also {
                    it.start()
                }

                notifyServerStarted(port)
            } catch (e: Exception) {
                LOG.error("Failed to start JetBridge server for project '${project.name}'", e)
                notifyServerError(e.message ?: "Unknown error")
            }
        }
    }

    /**
     * Stop the LSP server for this project.
     */
    fun stopServer() {
        serverLock.withLock {
            serverLauncher?.stop()
            serverLauncher = null
        }
    }

    /**
     * Restart the LSP server.
     */
    fun restartServer() {
        stopServer()
        startServer()
    }

    /**
     * Check if the server is running.
     */
    fun isServerRunning(): Boolean = serverLauncher?.isRunning() == true

    /**
     * Get the port the server is running on, or null if not running.
     */
    fun getPort(): Int? = serverLauncher?.getPort()

    private fun notifyServerStarted(port: Int) {
        try {
            NotificationGroupManager.getInstance()
                .getNotificationGroup("JetBridge")
                .createNotification(
                    "JetBridge LSP Server Started",
                    "Listening on port $port for project '${project.name}'",
                    NotificationType.INFORMATION
                )
                .notify(project)
        } catch (e: Exception) {
            LOG.warn("Failed to show notification: ${e.message}")
        }
    }

    private fun notifyServerError(error: String) {
        try {
            NotificationGroupManager.getInstance()
                .getNotificationGroup("JetBridge")
                .createNotification(
                    "JetBridge LSP Server Error",
                    "Failed to start server: $error",
                    NotificationType.ERROR
                )
                .notify(project)
        } catch (e: Exception) {
            LOG.warn("Failed to show error notification: ${e.message}")
        }
    }

    override fun dispose() {
        stopServer()
    }
}
