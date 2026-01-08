package wales.golden.mcptools.jetbridge.util

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.util.concurrency.AppExecutorUtil
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture

/**
 * Thread-safe executor for PSI access operations.
 *
 * All PSI access must be wrapped in a read action.
 * Index-dependent operations must wait for smart mode.
 */
object ReadActionExecutor {

    /**
     * Execute a read action synchronously.
     * Use for simple, fast operations.
     *
     * @param block The code to execute with read access
     * @return The result of the block
     */
    fun <T> readAction(block: () -> T): T {
        return ApplicationManager.getApplication().runReadAction<T> { block() }
    }

    /**
     * Execute a read action that requires smart mode (index access).
     * Blocks until indexes are ready, then executes.
     *
     * @param project The project context
     * @param block The code to execute with read access in smart mode
     * @return The result of the block
     */
    fun <T> smartReadAction(project: Project, block: () -> T): T {
        return DumbService.getInstance(project).runReadActionInSmartMode<T> { block() }
    }

    /**
     * Execute a read action asynchronously.
     * Returns a CompletableFuture that completes when the action finishes.
     *
     * @param block The code to execute with read access
     * @return A future that will contain the result
     */
    fun <T> asyncReadAction(block: () -> T): CompletableFuture<T> {
        val future = CompletableFuture<T>()

        AppExecutorUtil.getAppExecutorService().submit {
            try {
                val result = readAction(block)
                future.complete(result)
            } catch (e: ProcessCanceledException) {
                future.completeExceptionally(e)
            } catch (e: Exception) {
                future.completeExceptionally(e)
            }
        }

        return future
    }

    /**
     * Execute a smart read action asynchronously.
     * Waits for indexes, then executes on a background thread.
     *
     * @param project The project context
     * @param block The code to execute with read access in smart mode
     * @return A future that will contain the result
     */
    fun <T> asyncSmartReadAction(project: Project, block: () -> T): CompletableFuture<T> {
        val future = CompletableFuture<T>()

        AppExecutorUtil.getAppExecutorService().submit {
            try {
                val result = smartReadAction(project, block)
                future.complete(result)
            } catch (e: ProcessCanceledException) {
                future.completeExceptionally(e)
            } catch (e: Exception) {
                future.completeExceptionally(e)
            }
        }

        return future
    }

    /**
     * Execute a non-blocking read action that can be cancelled if a write action is pending.
     * Use for potentially long-running operations.
     *
     * @param project The project context
     * @param block The code to execute
     * @return A future that will contain the result
     */
    fun <T> nonBlockingReadAction(project: Project, block: () -> T): CompletableFuture<T> {
        val future = CompletableFuture<T>()

        ReadAction.nonBlocking(Callable { block() })
            .inSmartMode(project)
            .expireWith(project)
            .submit(AppExecutorUtil.getAppExecutorService())
            .onSuccess { result ->
                future.complete(result)
            }
            .onError { error ->
                future.completeExceptionally(error)
            }

        return future
    }
}
