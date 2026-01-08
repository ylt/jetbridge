package wales.golden.mcptools.jetbridge.service

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.*

/**
 * Application-level settings for JetBridge.
 *
 * Persists settings to jetbridge.xml in the IDE config directory.
 */
@Service(Service.Level.APP)
@State(
    name = "JetBridgeSettings",
    storages = [Storage("jetbridge.xml")]
)
class JetBridgeSettingsService : PersistentStateComponent<JetBridgeSettingsService.State> {

    companion object {
        fun getInstance(): JetBridgeSettingsService =
            ApplicationManager.getApplication().getService(JetBridgeSettingsService::class.java)
    }

    /**
     * Persisted state.
     */
    data class State(
        var autoStart: Boolean = true,
        var basePort: Int = 9257
    )

    private var state = State()

    /**
     * Whether to auto-start the LSP server when a project opens.
     */
    var autoStart: Boolean
        get() = state.autoStart
        set(value) { state.autoStart = value }

    /**
     * Base port for LSP servers. Each project gets a port starting from this.
     */
    var basePort: Int
        get() = state.basePort
        set(value) { state.basePort = value }

    override fun getState(): State = state

    override fun loadState(state: State) {
        this.state = state
    }
}
