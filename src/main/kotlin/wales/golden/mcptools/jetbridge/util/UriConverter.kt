package wales.golden.mcptools.jetbridge.util

import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Converts between LSP file URIs and IntelliJ VirtualFiles.
 *
 * LSP uses file:// URIs (RFC 8089).
 * IntelliJ uses VirtualFile objects.
 */
object UriConverter {

    /**
     * Convert LSP file URI to IntelliJ VirtualFile.
     * Handles file:// URIs and normalizes paths.
     *
     * @param uri The LSP file URI (e.g., "file:///home/user/project/file.rb")
     * @return The VirtualFile, or null if not found
     */
    fun uriToVirtualFile(uri: String): VirtualFile? {
        return try {
            val path = uriToPath(uri)
            LocalFileSystem.getInstance().findFileByPath(path)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Convert LSP file URI to file path string.
     */
    fun uriToPath(uri: String): String {
        return try {
            val parsed = URI(uri)
            var path = URLDecoder.decode(parsed.path, StandardCharsets.UTF_8)

            // Handle Windows paths: /C:/... -> C:/...
            if (path.matches(Regex("^/[A-Za-z]:.*"))) {
                path = path.substring(1)
            }

            path
        } catch (e: Exception) {
            // Fallback: try direct parsing
            val withoutScheme = uri.removePrefix("file://").removePrefix("file:")
            val decoded = URLDecoder.decode(withoutScheme, StandardCharsets.UTF_8)

            // Handle Windows paths
            if (decoded.matches(Regex("^/[A-Za-z]:.*"))) {
                decoded.substring(1)
            } else {
                decoded
            }
        }
    }

    /**
     * Convert IntelliJ VirtualFile to LSP file URI.
     */
    fun virtualFileToUri(file: VirtualFile): String {
        return pathToUri(file.path)
    }

    /**
     * Convert file path to LSP file URI.
     */
    fun pathToUri(path: String): String {
        // Normalize path separators
        val normalizedPath = path.replace('\\', '/')

        // Encode path components (but not the slashes)
        val encodedPath = normalizedPath.split("/").joinToString("/") { segment ->
            if (segment.isEmpty()) {
                segment
            } else {
                URLEncoder.encode(segment, StandardCharsets.UTF_8)
                    .replace("+", "%20")
            }
        }

        return if (normalizedPath.matches(Regex("^[A-Za-z]:.*"))) {
            // Windows path: C:/... -> file:///C:/...
            "file:///$encodedPath"
        } else {
            // Unix path: /home/... -> file:///home/...
            "file://$encodedPath"
        }
    }
}
