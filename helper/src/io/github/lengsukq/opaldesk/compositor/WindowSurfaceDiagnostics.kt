package io.github.lengsukq.opaldesk.compositor

import android.graphics.Matrix
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.protocol.CompositorWindow

internal data class WindowSurfaceDiagnosticSetup(
    val workspaceMode: WorkspaceMode,
    val savedCropDp: Int?,
    val overrideCropDp: Int?,
    val requestedCropPx: Int,
)

/** Called only for the first live frame of a surface or for a settled crop/mode change. */
internal class WindowSurfaceDiagnostics {
    private var lastSetup: WindowSurfaceDiagnosticSetup? = null

    fun firstFrame(window: CompositorWindow, view: FixedBufferTextureView, setup: WindowSurfaceDiagnosticSetup) {
        record("first_frame", window, view, setup)
    }

    fun settledSetup(window: CompositorWindow, view: FixedBufferTextureView, setup: WindowSurfaceDiagnosticSetup) {
        if (lastSetup != null && lastSetup != setup) record("crop_setup_changed", window, view, setup)
    }

    private fun record(stage: String, window: CompositorWindow, view: FixedBufferTextureView, setup: WindowSurfaceDiagnosticSetup) {
        lastSetup = setup
        val values = FloatArray(9)
        view.getTransform(Matrix()).getValues(values)
        OpalLogStore.i(
            "DisplayDiag",
            "surface=$stage wid=${window.windowId} tid=${window.taskId} display=${window.displayId} " +
                "mode=${setup.workspaceMode} presentation=${window.presentation} " +
                "view=${view.width}x${view.height} requestedBuffer=${view.requestedBufferSize()} " +
                "contentDpi=${window.contentDpi} requestedCropPx=${setup.requestedCropPx} " +
                "appliedCropPx=${view.lastAppliedCropPx} savedCropDp=${setup.savedCropDp ?: "unset"} " +
                "overrideCropDp=${setup.overrideCropDp ?: "unset"} " +
                "viewScale=${values[Matrix.MSCALE_X]},${values[Matrix.MSCALE_Y]} " +
                "viewTranslate=${values[Matrix.MTRANS_X]},${values[Matrix.MTRANS_Y]} " +
                "producerUv=${producerUv(view)} actualProducerBuffer=unavailable",
        )
    }

    private fun producerUv(view: FixedBufferTextureView): String {
        val texture = view.surfaceTexture ?: return "unavailable"
        // Public Android APIs expose the frame's UV transform but not its producer buffer width/height.
        // Do not read back pixels, call private APIs, or label requested dimensions as actual.
        return runCatching {
            val uv = FloatArray(16)
            texture.getTransformMatrix(uv)
            "${uv[0]},${uv[1]},${uv[4]},${uv[5]},${uv[12]},${uv[13]}"
        }.getOrDefault("unavailable")
    }
}
