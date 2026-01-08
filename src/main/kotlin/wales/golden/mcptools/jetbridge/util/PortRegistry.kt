package wales.golden.mcptools.jetbridge.util

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import java.io.File
import java.security.MessageDigest

/**
 * Manages port registration files in ~/.jetbridge/ for client discovery.
 *
 * When a project's LSP server starts, a JSON file is written to ~/.jetbridge/<hash>.json
 * containing the port, project path, and project name.
 *
 * When the server stops, the file is deleted.
 */
object PortRegistry {

    private val LOG = Logger.getInstance(PortRegistry::class.java)
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()

    private const val REGISTRY_DIR_NAME = ".jetbridge"

    /**
     * Data written to the registry file.
     */
    data class PortInfo(
        val port: Int,
        val projectPath: String,
        val projectName: String,
        val pid: Long = ProcessHandle.current().pid()
    )

    /**
     * Get the registry directory (~/.jetbridge/).
     * Creates it if it doesn't exist.
     */
    fun getRegistryDir(): File {
        val userHome = System.getProperty("user.home")
        val registryDir = File(userHome, REGISTRY_DIR_NAME)

        if (!registryDir.exists()) {
            registryDir.mkdirs()
        }

        return registryDir
    }

    /**
     * Generate a unique hash for a project based on its path.
     */
    fun projectHash(project: Project): String {
        val projectPath = project.basePath ?: project.name
        val digest = MessageDigest.getInstance("SHA-256")
        val hashBytes = digest.digest(projectPath.toByteArray())
        return hashBytes.take(8).joinToString("") { "%02x".format(it) }
    }

    /**
     * Get the registry file path for a project.
     */
    fun getRegistryFile(project: Project): File {
        val hash = projectHash(project)
        return File(getRegistryDir(), "$hash.json")
    }

    /**
     * Register a port for a project.
     * Writes the port info to ~/.jetbridge/<hash>.json
     */
    fun register(project: Project, port: Int) {
        try {
            val projectPath = project.basePath ?: project.name
            val projectName = project.name

            val portInfo = PortInfo(
                port = port,
                projectPath = projectPath,
                projectName = projectName
            )

            val registryFile = getRegistryFile(project)
            registryFile.writeText(gson.toJson(portInfo))

            LOG.info("Registered port $port for project '$projectName' at ${registryFile.absolutePath}")
        } catch (e: Exception) {
            LOG.warn("Failed to register port for project: ${e.message}", e)
        }
    }

    /**
     * Unregister a project's port.
     * Deletes the registry file.
     */
    fun unregister(project: Project) {
        try {
            val registryFile = getRegistryFile(project)
            if (registryFile.exists()) {
                registryFile.delete()
                LOG.info("Unregistered port for project '${project.name}'")
            }
        } catch (e: Exception) {
            LOG.warn("Failed to unregister port for project: ${e.message}", e)
        }
    }

    /**
     * List all registered ports.
     * Useful for debugging and client discovery.
     */
    fun listAll(): List<PortInfo> {
        val registryDir = getRegistryDir()
        if (!registryDir.exists()) return emptyList()

        return registryDir.listFiles { file -> file.extension == "json" }
            ?.mapNotNull { file ->
                try {
                    gson.fromJson(file.readText(), PortInfo::class.java)
                } catch (e: Exception) {
                    LOG.debug("Failed to read registry file ${file.name}: ${e.message}")
                    null
                }
            }
            ?: emptyList()
    }

    /**
     * Clean up stale registry files (from crashed processes).
     * Checks if the PID is still running.
     */
    fun cleanupStale() {
        val registryDir = getRegistryDir()
        if (!registryDir.exists()) return

        registryDir.listFiles { file -> file.extension == "json" }?.forEach { file ->
            try {
                val portInfo = gson.fromJson(file.readText(), PortInfo::class.java)
                val processHandle = ProcessHandle.of(portInfo.pid)

                if (processHandle.isEmpty) {
                    // Process is not running, clean up
                    file.delete()
                    LOG.info("Cleaned up stale registry file for project '${portInfo.projectName}' (PID ${portInfo.pid} not running)")
                }
            } catch (e: Exception) {
                LOG.debug("Failed to check registry file ${file.name}: ${e.message}")
            }
        }
    }
}
