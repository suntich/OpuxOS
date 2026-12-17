package io.github.lengsukq.opaldesk.compositor

import android.os.IBinder
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.prefs.SavedLayoutWindow
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.WindowRect
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

class WorkspaceQuickIssuedTest {
    private val binder = Proxy.newProxyInstance(
        IBinder::class.java.classLoader, arrayOf(IBinder::class.java),
    ) { proxy, method, arguments ->
        when (method.name) {
            "equals" -> proxy === arguments?.firstOrNull()
            "hashCode" -> System.identityHashCode(proxy)
            "isBinderAlive", "pingBinder" -> true
            else -> null
        }
    } as IBinder
    private val workspace = WorkspaceBinding(DesktopRenderGrant(binder, binder, 123, 42), 1, 10, "cast:peer", false, 1280, 960)
    private val stage = WorkspaceQuickBoundary(workspace, WorkspaceMode.STAGE, 1L)
    private val app = WorkspaceQuickSelection.App(InstalledAppEntry("org.example", "Main", "App", 999))
    private val window = WorkspaceQuickSelection.Window(9, "org.example#u999", 1)
    private val group = WorkspaceQuickSelection.Group(StageTaskGroup(3, "Group", setOf(9)))
    private val issued = WorkspaceQuickIssued(
        WorkspaceQuickSnapshot("token-a", WorkspaceMode.STAGE, "Slot", emptyList(), emptyList(), emptyList(), emptyList()),
        stage, mapOf("a_0" to app, "w_9" to window, "g_3" to group),
    )

    @Test fun selections_are_typed_and_keep_the_exact_android_profile() {
        assertEquals(app, issued.select(command(WorkspaceQuickOp.LAUNCH, "a_0"), stage))
        assertEquals(999, (issued.select(command(WorkspaceQuickOp.LAUNCH, "a_0"), stage) as WorkspaceQuickSelection.App).entry.userId)
        assertEquals(window, issued.select(command(WorkspaceQuickOp.FOCUS, "w_9"), stage))
        assertEquals(group, issued.select(command(WorkspaceQuickOp.SWITCH_GROUP, "g_3"), stage))
        assertNull(issued.select(command(WorkspaceQuickOp.LAUNCH, "w_9"), stage))
        assertNull(issued.select(command(WorkspaceQuickOp.FOCUS, "a_0"), stage))
        assertNull(issued.select(command(WorkspaceQuickOp.SWITCH_GROUP, "g_99"), stage))
    }

    @Test fun changed_grant_output_mode_slot_or_revision_never_dispatches_an_old_selection() {
        val request = command(WorkspaceQuickOp.LAUNCH, "a_0")
        assertNull(issued.select(request.copy(scope = "token-b"), stage))
        assertNull(issued.select(request, stage.copy(modeRevision = 2L)))
        assertNull(issued.select(request, stage.copy(mode = WorkspaceMode.MULTITASK)))
        assertNull(issued.select(request, stage.copy(workspace = workspace.copy(slot = 2))))
        assertNull(issued.select(request, stage.copy(workspace = workspace.copy(revision = 11L))))
        assertNull(issued.select(request, stage.copy(workspace = workspace.copy(target = "physical:tv"))))
        assertNull(issued.select(request, stage.copy(workspace = workspace.copy(grant = workspace.grant.copy(generation = 124L)))))
    }

    @Test fun response_keeps_old_device_state_contract_and_omits_local_app_metadata() {
        val row = WorkspaceQuickRow("a_0", "App", "Clone", active = true, app = app.entry)
        val snapshot = issued.snapshot.copy(apps = listOf(row))
        val encoded = org.json.JSONObject(WorkspaceQuickResult(WorkspaceQuickState.OK, snapshot).json("request-1"))
        assertEquals("request-1", encoded.getString("requestId"))
        assertEquals("stage", encoded.getJSONObject("snapshot").getString("mode"))
        val appRow = encoded.getJSONObject("snapshot").getJSONArray("apps").getJSONObject(0)
        assertEquals("App", appRow.getString("label"))
        assertFalse(appRow.has("package"))
        assertFalse(appRow.has("app"))
    }

    @Test fun stage_diagram_scales_saved_entries_into_current_work_area() {
        val left = SavedLayoutWindow(pkg = "sample", leftRatio = 0f, topRatio = 0f, rightRatio = .5f, bottomRatio = 1f)
        val group = StageTaskGroup(1, "Not sent in geometry", setOf(), listOf(left))
        val area = WindowRect(256, 96, 1280, 864)
        val diagram = workspaceQuickGroupDiagram(group, CompositorScene(), workspace, area, null, 1f, false)
        assertEquals(listOf(listOf(.2f, .1f, .6f, .9f)), diagram)
        val diagramRow = WorkspaceQuickRow("g_1", "Group", diagram = diagram).json()
        assertEquals(4, diagramRow.getJSONArray("diagram").getJSONArray(0).length())
        assertFalse(diagramRow.toString().contains("sample"))
    }

    private fun command(op: WorkspaceQuickOp, id: String) = WorkspaceQuickCommand(op, "token-a", id)
}
