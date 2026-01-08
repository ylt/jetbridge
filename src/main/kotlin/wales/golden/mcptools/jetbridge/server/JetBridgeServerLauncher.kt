package wales.golden.mcptools.jetbridge.server

import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import org.eclipse.lsp4j.jsonrpc.Launcher
import org.eclipse.lsp4j.services.LanguageClient
import wales.golden.mcptools.jetbridge.util.PortRegistry
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.concurrent.thread

/**
 * Manages the TCP server socket for LSP connections.
 *
 * Accepts client connections and creates LSP4J launchers for each.
 * Handles multiple concurrent clients (though typically only one is expected).
 */
class JetBridgeServerLauncher(
    private val project: Project,
    private val port: Int
) : Disposable {

    companion object {
        private val LOG = Logger.getInstance(JetBridgeServerLauncher::class.java)
        private const val BASE_PORT = 9257
        private const val MAX_PORT_ATTEMPTS = 100

        /**
         * Find an available port starting from BASE_PORT.
         */
        fun findAvailablePort(): Int {
            for (i in 0 until MAX_PORT_ATTEMPTS) {
                val port = BASE_PORT + i
                try {
                    ServerSocket(port).use {
                        return port
                    }
                } catch (e: IOException) {
                    // Port in use, try next
                }
            }
            throw IOException("No available port found in range $BASE_PORT-${BASE_PORT + MAX_PORT_ATTEMPTS}")
        }
    }

    private var serverSocket: ServerSocket? = null
    private var serverThread: Thread? = null
    private val clients = ConcurrentHashMap<Socket, Future<*>>()
    private val executor: ExecutorService = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "JetBridge-Worker-${project.name}").apply {
            isDaemon = true
        }
    }

    @Volatile
    private var running = false

    /**
     * Start the LSP server on the configured port.
     */
    fun start() {
        if (running) {
            LOG.warn("Server already running for project '${project.name}'")
            return
        }

        serverThread = thread(name = "JetBridge-Server-${project.name}") {
            try {
                // Bind to 0.0.0.0 to allow connections from WSL
                serverSocket = ServerSocket(port, 50, InetAddress.getByName("0.0.0.0"))
                running = true

                LOG.info("JetBridge LSP server started on 0.0.0.0:$port for project: ${project.name}")

                // Register port for client discovery
                PortRegistry.register(project, port)

                while (running) {
                    try {
                        val clientSocket = serverSocket?.accept() ?: break
                        LOG.info("Client connected from ${clientSocket.inetAddress}")
                        handleClient(clientSocket)
                    } catch (e: SocketException) {
                        if (running) {
                            LOG.warn("Socket exception while accepting client", e)
                        }
                        // Expected when server is stopping
                    }
                }
            } catch (e: Exception) {
                LOG.error("Failed to start JetBridge server on port $port", e)
            }
        }
    }

    /**
     * Handle a new client connection.
     * Creates an LSP4J launcher and starts processing messages.
     */
    private fun handleClient(socket: Socket) {
        try {
            val server = JetBridgeLspServer(project)

            val launcher: Launcher<LanguageClient> = Launcher.Builder<LanguageClient>()
                .setLocalService(server)
                .setRemoteInterface(LanguageClient::class.java)
                .setInput(socket.getInputStream())
                .setOutput(socket.getOutputStream())
                .setExecutorService(executor)
                .create()

            // Connect the client proxy to the server
            server.connect(launcher.remoteProxy)

            // Start listening in background
            val future = launcher.startListening()
            clients[socket] = future

            // Monitor connection and clean up when client disconnects
            executor.submit {
                try {
                    future.get()
                } catch (e: Exception) {
                    LOG.debug("Client disconnected: ${e.message}")
                } finally {
                    clients.remove(socket)
                    try {
                        socket.close()
                    } catch (e: Exception) {
                        // Ignore
                    }
                    LOG.info("Client connection closed")
                }
            }
        } catch (e: Exception) {
            LOG.error("Failed to handle client connection", e)
            try {
                socket.close()
            } catch (ex: Exception) {
                // Ignore
            }
        }
    }

    /**
     * Stop the LSP server and close all connections.
     */
    fun stop() {
        if (!running) return

        running = false

        // Unregister port
        PortRegistry.unregister(project)

        // Close all client connections
        clients.keys.forEach { socket ->
            try {
                socket.close()
            } catch (e: Exception) {
                // Ignore
            }
        }
        clients.clear()

        // Close server socket
        try {
            serverSocket?.close()
        } catch (e: Exception) {
            // Ignore
        }

        serverThread?.interrupt()
        executor.shutdown()

        LOG.info("JetBridge LSP server stopped for project: ${project.name}")
    }

    /**
     * Get the port this server is running on.
     */
    fun getPort(): Int = port

    /**
     * Check if the server is running.
     */
    fun isRunning(): Boolean = running

    override fun dispose() {
        stop()
    }
}
