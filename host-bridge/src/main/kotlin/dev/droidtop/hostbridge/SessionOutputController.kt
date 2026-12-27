package dev.droidtop.hostbridge

/**
 * The session's one virtual output lifecycle, selected from the connected
 * compositor. All operations run off the UI thread, under the session lock.
 */
interface SessionOutputController {
    suspend fun create(width: Int, height: Int, scale: Double, x: Int): String?
    suspend fun place(name: String, width: Int, height: Int, scale: Double, x: Int): Boolean
    suspend fun resizePrimary(name: String, width: Int, height: Int, scale: Double): Boolean
    suspend fun unplug(name: String): Boolean
}

/** The one private hosted-protocol client; this seam allows refused replies to be tested. */
internal interface HostedOutputEndpoint {
    suspend fun create(width: Int, height: Int, x: Int, scale: Double): HostedOutputResult
    suspend fun configure(name: String, width: Int, height: Int, x: Int, scale: Double): HostedOutputResult
    suspend fun remove(name: String): HostedOutputResult
    fun placements(): List<OutputPlacement>
    fun stopPresenting(name: String)
}

/** Carabiner owns virtual outputs; its private host protocol both sizes and places them. */
class HostedOutputs internal constructor(private val endpoint: HostedOutputEndpoint) : SessionOutputController {
    constructor(bridge: HostBridge) : this(object : HostedOutputEndpoint {
        override suspend fun create(width: Int, height: Int, x: Int, scale: Double) =
            bridge.createHostedOutput(width, height, x, 0, scale).also { report("create", it) }
        override suspend fun configure(name: String, width: Int, height: Int, x: Int, scale: Double) =
            bridge.configureHostedOutput(name, width, height, x, 0, scale).also { report("configure", it) }
        override suspend fun remove(name: String) = bridge.removeHostedOutput(name).also { report("remove", it) }
        override fun placements() = bridge.outputPlacements()
        override fun stopPresenting(name: String) = bridge.stopPresenting(name)
    })

    override suspend fun create(width: Int, height: Int, scale: Double, x: Int): String? =
        endpoint.create(width, height, x, scale).takeIf {
            it.success && DesktopOutputs.isOutputName(it.name)
        }?.name

    override suspend fun place(name: String, width: Int, height: Int, scale: Double, x: Int): Boolean {
        // A duplicate surface callback isn't a topology change. Avoid pausing
        // pointer admission unless the authoritative reported geometry differs.
        if (DesktopOutputs.hostedReports(endpoint.placements(), name, width, height, scale, x)) return true
        return endpoint.configure(name, width, height, x, scale).confirms(name)
    }

    override suspend fun resizePrimary(name: String, width: Int, height: Int, scale: Double): Boolean =
        place(name, width, height, scale, 0)

    override suspend fun unplug(name: String): Boolean {
        // Don't stop presenting a display the compositor refused to remove.
        if (!endpoint.remove(name).confirms(name)) return false
        endpoint.stopPresenting(name)
        return true
    }

    private fun HostedOutputResult.confirms(name: String) = success && this.name == name

    private companion object {
        fun report(operation: String, result: HostedOutputResult) {
            if (!result.success) android.util.Log.w("hostbridge.outputs", "Hosted output $operation refused: ${result.reason}")
        }
    }
}
