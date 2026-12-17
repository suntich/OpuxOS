package io.github.lengsukq.opaldesk.l10n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanguagePriorityTest {
    @Test fun legacyValuesMigrateWithoutChangingSystemDefault() {
        assertTrue(LanguagePriority.migrate(null, "system").followsSystem)
        assertEquals(listOf("zh-CN"), LanguagePriority.migrate(null, "zh_CN").tags)
        assertEquals(listOf("en"), LanguagePriority.migrate(null, "en").tags)
        assertTrue(LanguagePriority.migrate("", "en").followsSystem)
    }

    @Test fun canonicalDedupKeepsOrderAndAllowsThreeSelections() {
        val priority = LanguagePriority.of(listOf("zh_TW", "JA-jp", "zh-tw", "en", "fr"))
        assertEquals(listOf("zh-TW", "ja-JP", "en"), priority.tags)
        assertEquals(listOf("ja-JP", "zh-TW", "en"), priority.move(0, 1).tags)
        assertEquals(listOf("zh-TW", "en"), priority.remove("ja-JP").tags)
        assertEquals(listOf("zh-Hant", "en-US", "ja"), LanguagePriority.of(emptyList())
            .requested(listOf("zh-Hant", "en-US", "ja", "de")))
    }

    @Test fun fallbackRespectsScriptAndRegion() {
        assertEquals(listOf("zh-TW", "zh-Hant"), LanguagePriority.variants("zh_TW"))
        assertEquals(listOf("zh-CN", "zh-Hans"), LanguagePriority.variants("zh-CN"))
        assertEquals(listOf("sr-Latn-RS", "sr-Latn"), LanguagePriority.variants("sr-Latn-RS"))
        assertEquals(listOf("pt-BR", "pt"), LanguagePriority.variants("pt-BR"))
        assertNull(LanguagePriority.canonical("not-a-valid_tag-"))
    }

    @Test fun eachMessageTriesThreeChosenLanguagesAndRemovalPreservesOrder() {
        val requested = LanguagePriority.of(listOf("zh-TW", "ja-JP", "en"))
        val zh = LanguageDictionary("zh-Hant", "繁體中文", "zh", mapOf("one" to NamedMessage.Plain("第一")))
        val ja = LanguageDictionary("ja", "日本語", "ja",
            mapOf("one" to NamedMessage.Plain("一番"), "two" to NamedMessage.Plain("二番")))
        val catalogs = listOf(zh, ja).associateBy { it.tag }
        fun lookup(lookup: LanguageLookup, key: String, trustedOnly: Boolean = false) =
            lookup.text(key, trustedOnly, { "built-in $it" }, { message, keyTag ->
                NamedMessages.render(message, emptySet(), emptyMap(), keyTag, { _, _ -> "other" }, { v, _ -> v.toString() })
            })
        val original = LanguageLookup(requested.tags, catalogs)
        assertEquals("zh-Hant", original.primaryTag)
        assertEquals("第一", lookup(original, "one"))
        assertEquals("二番", lookup(original, "two"))
        assertEquals("built-in en", lookup(original, "new_feature"))
        assertEquals("built-in en", lookup(original, "one", trustedOnly = true))

        val afterRemoval = LanguageLookup(requested.tags, catalogs - zh.tag)
        assertEquals("ja", afterRemoval.primaryTag)
        assertEquals("一番", lookup(afterRemoval, "one"))
        assertEquals("zh-TW", requested.tags.first())
        assertEquals("第一", lookup(LanguageLookup(requested.tags, catalogs), "one"))
    }

    @Test fun invalidParametersAndPluralFormsNeverMaskAValidLaterTranslation() {
        val spanish = LanguageDictionary("es", "Español", "es", mapOf("count" to NamedMessage.Plain("{unexpected}")))
        val polish = LanguageDictionary("pl", "Polski", "pl",
            mapOf("count" to NamedMessage.Plural("n", mapOf("few" to "{n} okna", "other" to "{n} okien"))))
        val lookup = LanguageLookup(listOf("es", "pl", "en"), listOf(spanish, polish).associateBy { it.tag })
        val rendered = lookup.text("count", false, { "trusted $it" }, { message, tag ->
            NamedMessages.render(message, setOf("n"), mapOf("n" to 3), tag, { _, _ -> "few" }, { v, _ -> v.toString() })
        })
        assertEquals("3 okna", rendered)
        assertNull(NamedMessages.render(polish.messages.getValue("count"), setOf("n"), mapOf("n" to "3"), "pl",
            { _, _ -> "few" }, { v, _ -> v.toString() }))
        assertFalse(NamedMessages.isPlainTemplate(" "))
        assertFalse(NamedMessages.isPlainTemplate("{missing"))
    }

    @Test fun communityTextCannotRelabelGrantsMediaOrDestructiveActions() {
        listOf("automation_mcp_capture_grant", "automation_mcp_copy", "home_local_net_grant",
            "settings_call_sub", "notif_enable_btn", "settings_ble_grant_btn", "peercast_stop_cam",
            "viewer_chip_mute_mic", "viewer_chip_camera", "viewer_chip_disconnect", "taskbar_fs_exit_app",
            "cast_exit_local_fullscreen", "slot_exit_discard", "wm_discard", "wm_exit_save_config_only",
            "multitask_close_release", "interconnect_revoke_all", "activation_pc_copy_btn").forEach { key -> assertFalse(key, AndroidPackStrings.permittedResource(key)) }
        assertFalse(AndroidPackStrings.permittedSemantic("ui.media_and_clock_widgets.grant_access.a3bcd4f3"))
        assertFalse(AndroidPackStrings.permittedSemantic("ui.dex_windows_settings.close_all.f9ebaf83"))
        assertTrue(AndroidPackStrings.permittedResource("wm_apps"))
        assertTrue(AndroidPackStrings.permittedResource("multitask_split_ratio"))
    }

    @Test fun downloadDestinationsStayTrustedAcrossGalleryAndUpdates() {
        listOf("github_routes_hint", "github_routes_legacy", "update_route_direct", "update_route_title",
            "online_wallpaper_route", "online_wallpaper_route_changed", "online_wallpaper_direct",
            "online_wallpaper_proxy").forEach { key ->
            assertFalse(key, AndroidPackStrings.permittedResource(key))
        }
        assertTrue(AndroidPackStrings.permittedResource("online_wallpaper_gallery"))
    }

    @Test fun numberedNativeArgumentsProduceTypedNamedSlots() {
        val arguments = AndroidPackStrings.arguments("From %2\$s · %1\$d%%", arrayOf<Any>(12, "Opal"))!!
        assertEquals("From {arg2} · {arg1}%", arguments.template)
        assertEquals(mapOf("arg1" to 12, "arg2" to "Opal"), arguments.values)
        assertNull(AndroidPackStrings.arguments("Battery %d", arrayOf("wrong type")))
        assertFalse(AndroidPackStrings.permittedResource("confirm_install_plugin"))
        assertTrue(AndroidPackStrings.permittedResource("widget_store_title"))
        assertTrue(AndroidPackStrings.permittedSemantic("extensions.installed"))
        assertFalse(AndroidPackStrings.permittedSemantic("extensions.confirm_install"))
    }
}
