"""Regression tests for ordinary translation-key discovery and migration."""
import json
import re
import runpy
import unittest
from pathlib import Path

SCRIPTS = Path(__file__).resolve().parent
MODULE = runpy.run_path(str(SCRIPTS / "resource-packs-language-keys.py"))
MIGRATE = MODULE["translate_literals"]
SCHEMA = MODULE["export_schema"]


class ResourceLanguageKeysTest(unittest.TestCase):
    def test_desktop_component_keys_are_derived_from_actual_registries(self):
        models = MODULE["model_dictionary"]()
        self.assertEqual("Clock & Focus Timer".lower(), models["android-host.widget.clock_timer.title"].lower())
        self.assertIn("android-host.settings.item.dock_size", models)
        self.assertIn("android-host.dock.dock_perf_power.title", models)
        self.assertIn("android-host.bar.battery.label", models)
        self.assertNotIn("android-host.bar.close.label", models)

    def test_only_plain_presentation_is_migrated(self):
        path = Path("settings/Test.kt")
        statement = 'val title = if (zh) "槽位 ${slot.id + 1}" else "Slot ${slot.id + 1}"'
        converted = MIGRATE(path, statement)
        self.assertIn('"Slot {arg1}"', converted)
        self.assertIn('packArgument(slot.id + 1)', converted)
        pattern = 'DateTimeFormatter.ofPattern(if (zh) "M月d日" else "MMM d")'
        self.assertEqual(pattern, MIGRATE(path, pattern))
        pairing = 'if (zh) "确认配对" else "Confirm pairing"'
        self.assertEqual(pairing, MIGRATE(path, pairing))
        different = 'if (zh) "名称 $name" else "Number $count"'
        self.assertEqual(different, MIGRATE(path, different))

    def test_literal_percent_and_workspace_count_use_native_arguments(self):
        resources = MODULE["resources"]("helper", "android-host")
        schema = SCHEMA(resources)["ordinary"]
        self.assertEqual({"source": "{arg1} windows", "parameters": {"arg1": "integer"}},
                         schema["android-host.res.wm_apps"])
        label = schema["android-host.res.display_supersample_balanced_hint"]
        self.assertIn("40% less", label["source"])
        self.assertEqual({}, label["parameters"])

    def test_protected_host_and_receiver_actions_are_not_exported(self):
        resources = MODULE["resources"]("helper", "android-host")
        resources.update(MODULE["resources"]("receiver", "android-cast"))
        schema = SCHEMA(resources)["ordinary"]
        for key in ("android-host.res.automation_mcp_capture_grant", "android-host.res.slot_exit_discard",
                    "android-host.res.wm_discard", "android-host.res.multitask_close_drop",
                    "android-host.res.multitask_close_release", "android-host.res.window_action_close",
                    "android-host.res.github_routes_hint", "android-host.res.github_routes_legacy",
                    "android-host.res.update_route_direct", "android-host.res.update_route_title",
                    "android-host.res.online_wallpaper_route", "android-host.res.online_wallpaper_route_changed",
                    "android-host.res.online_wallpaper_direct", "android-host.res.online_wallpaper_proxy",
                    "android-cast.res.viewer_chip_mic",
                    "android-cast.res.viewer_exit_fullscreen", "android-cast.res.home_local_net_grant"):
            self.assertIn(key, resources)
            self.assertNotIn(key, schema)

    def test_android_placeholder_regexes_escape_both_literal_braces(self):
        # Android's ICU rejects an unescaped closing brace that OpenJDK accepts.
        shared = SCRIPTS.parent / "shared"
        for name in ("NamedMessages.kt", "ResourceContentPolicy.kt"):
            with self.subTest(source=name):
                source = next(shared.rglob(name)).read_text(encoding="utf-8")
                literal = re.search(r'val placeholder = Regex\(("[^"]*")\)', source)
                self.assertIsNotNone(literal)
                pattern = json.loads(literal.group(1))
                self.assertTrue(pattern.startswith(r"\{") and pattern.endswith(r"\}"), pattern)

    def test_compiled_resource_schema_has_typed_arguments_and_trust_exclusions(self):
        schema = SCHEMA({
            "android-host.res.normal_counter": "Items: %1$d, %.2f",
            "android-host.res.common_ok": "OK",
            "android-host.res.confirm_pairing": "Confirm pairing",
            "android-host.ui.topic.title": "Title {name}",
        })["ordinary"]
        # Explicit and implicit printf positions follow the native runtime. Prefer
        # explicit arguments for a schema reference that does not reuse arg1.
        self.assertNotIn("android-host.res.common_ok", schema)
        self.assertNotIn("android-host.res.confirm_pairing", schema)
        typed = MODULE["format_schema"]("%1$d units · %2$.2f s")
        self.assertEqual(("{arg1} units · {arg2} s", {"arg1": "integer", "arg2": "decimal"}), typed)
        self.assertEqual({"name": "text-or-number"}, schema["android-host.ui.topic.title"]["parameters"])


if __name__ == "__main__":
    unittest.main()
