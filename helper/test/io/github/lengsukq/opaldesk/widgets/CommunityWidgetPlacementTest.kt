package io.github.lengsukq.opaldesk.widgets

import io.github.lengsukq.opaldesk.prefs.DesktopAccent
import io.github.lengsukq.opaldesk.resourcepacks.InstalledResourcePack
import io.github.lengsukq.opaldesk.resourcepacks.ResourcePack
import io.github.lengsukq.opaldesk.resourcepacks.ResourcePackMetadata
import io.github.lengsukq.opaldesk.resourcepacks.ResourcePackState
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class CommunityWidgetPlacementTest {
    private val reference = CommunityWidgetRef("publisher.sample-kit", "clock_battery")

    @Test fun desktopKeepsComponentIdentityEvenWithoutPackage() {
        val widget = DesktopWidgetInstance("desktop_one", DesktopWidgetType.COMMUNITY_COMPONENT, 0, 0, 4, 2,
            reference.configJson())
        val restored = DesktopWidgetGridMath.deserializeInstances(DesktopWidgetGridMath.serializeInstances(listOf(widget))).single()
        assertEquals("desktop_one", restored.id)
        assertEquals(reference, CommunityWidgetRef.fromConfig(JSONObject(restored.configJson)))
        assertEquals(DesktopWidgetType.COMMUNITY_COMPONENT, restored.type)
    }

    @Test fun dockKeepsItsSavedPositionAndRecoversWhenDefinitionReturns() {
        val dock = listOf(DockWidgetType.TALLY.id, reference.dockId, DockWidgetType.MINI_MEDIA.id)
        val absent = resolveDockStack(dock, emptyMap())
        assertEquals(dock, absent.map { it.id })
        assertNull(absent[1].component)
        val component = CommunityWidget(reference, "Battery", setOf("dock"), listOf("battery"), "none", DesktopAccent.TEAL)
        assertEquals(component, resolveDockStack(dock, mapOf(reference to component))[1].component)
        assertEquals(dock, resolveDockStack(dock + dock, emptyMap()).map { it.id })
    }

    @Test fun appBindingsRequireAChosenMatchingActionAndSameAppProfile() {
        val app = WidgetAppShortcut("example.editor", "Editor", 10, "work")
        val widget = CommunityWidget(reference, "Launch", setOf("desktop"), emptyList(), "launch_app", DesktopAccent.DEFAULT)
        val config = JSONObject(reference.configJson()).put("boundAction", "launch_app").put("apps", JSONArray(listOf(app.appKey)))
        assertEquals(listOf(app.appKey), configuredCommunityApps(config, widget, listOf(app)))
        assertEquals(emptyList<String>(), configuredCommunityApps(config, widget, listOf(app.copy(userId = 0))))
        assertEquals(emptyList<String>(), configuredCommunityApps(config.put("boundAction", "launch_group"), widget, listOf(app)))
    }

    @Test fun anOldComponentButtonLosesAuthorityImmediatelyOnDisableRemovalOrReplacement() {
        val content = JSONObject().put("components", JSONArray().put(JSONObject()
            .put("id", reference.componentId).put("title", "Settings")
            .put("placements", JSONArray().put("desktop")).put("bindings", JSONArray())
            .put("action", "open_settings").put("accent", "default")))
        val meta = ResourcePackMetadata(
            reference.packId, "component", 1L, "stable", setOf("android-host"), "Test kit", "", "Tests",
        )
        val pack = ResourcePack(meta, content.toString())
        val button = communityWidgets(pack).single()
        fun state(active: ResourcePack, enabled: Boolean = true) =
            ResourcePackState(listOf(InstalledResourcePack(active, enabled, false)), null)

        assertTrue(button.isActionCurrent(state(pack)))
        assertFalse(button.isActionCurrent(state(pack, enabled = false)))
        assertFalse(button.isActionCurrent(ResourcePackState(emptyList(), null)))
        assertFalse(button.isActionCurrent(null))
        val replacement = ResourcePack(meta.copy(versionCode = 2L), content.toString())
        assertFalse(button.isActionCurrent(state(replacement)))
        assertTrue(communityWidgets(replacement).single().isActionCurrent(state(replacement)))
    }
}
