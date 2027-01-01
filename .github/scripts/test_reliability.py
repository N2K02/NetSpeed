"""Synthetic dumpsys regression cases; actual service/UI checks still run on the emulator."""
import unittest
from unittest.mock import patch
import reliability as r


class FocusTests(unittest.TestCase):
    def test_current_focus(self):
        text = "  mCurrentFocus=Window{f00 u0 com.example/.MainActivity}\n  mFocusedApp=ActivityRecord{old u0 com.other/.Main t4}\n"
        self.assertEqual(r.active_package(text, "mCurrentFocus"), ("com.example", True))

    def test_current_focus_other_package_does_not_match_prefix(self):
        text = "  mCurrentFocus=Window{f00 u0 com.example.other/.Main}\n"
        self.assertEqual(r.active_package(text, "mCurrentFocus"), ("com.example.other", True))

    def test_history_and_missing_fields_are_not_current(self):
        text = "  ActivityRecord{abc u0 com.example/.Main}\n  mLastFocusedApp=ActivityRecord{abc u0 com.example/.Main}"
        self.assertEqual(r.active_package(text, "mCurrentFocus"), (None, False))

    def test_explicit_null_never_falls_back(self):
        with patch.object(r, "shell", return_value="  mCurrentFocus=null") as call:
            self.assertIsNone(r.focus())
            call.assert_called_once_with("dumpsys window")

    def test_ambiguous_records_fail_closed(self):
        text = "  mCurrentFocus=Window{f00 u0 com.example/.Main}\n  mCurrentFocus=Window{f01 u0 com.other/.Main}"
        self.assertEqual(r.active_package(text, "mCurrentFocus"), (None, True))

    def test_full_window_then_top_resumed_when_current_field_unavailable(self):
        data = ["  mFocusedApp=ActivityRecord{abc u0 com.old/.Main}",
                "    topResumedActivity=ActivityRecord{def u0 com.example/.Main t1}"]
        with patch.object(r, "shell", side_effect=data):
            self.assertEqual(r.focus(), "com.example")

    def test_full_window_preferred_over_resumed_activity(self):
        with patch.object(r, "shell", return_value="  mCurrentFocus=Window{abc u0 com.android.launcher3/.Launcher}") as call:
            self.assertEqual(r.focus(), "com.android.launcher3")
            call.assert_called_once_with("dumpsys window")


class DashboardVariantTests(unittest.TestCase):
    def test_checks_all_requested_semantic_controls_and_restores_font(self):
        with patch.object(r, "shell", return_value="1.0") as shell, \
             patch.object(r, "wait"), patch.object(r.time, "sleep"), \
             patch.object(r, "tap_target") as target, patch.object(r, "screenshot") as shot:
            r.ui_variant("com.example", ".", "Quit", additional_labels=("Download", "Upload"))
            self.assertEqual([call.args for call in target.call_args_list],
                             [("com.example", "Quit"), ("com.example", "Download"), ("com.example", "Upload")])
            shot.assert_called_once()
            self.assertIn("settings put system font_scale 1.0", [call.args[0] for call in shell.call_args_list])

    def test_missing_metric_still_restores_font_and_does_not_certify_screenshot(self):
        with patch.object(r, "shell", return_value="1.0") as shell, \
             patch.object(r, "wait"), patch.object(r.time, "sleep"), \
             patch.object(r, "tap_target", side_effect=[(10, 10), AssertionError("missing Download")]), \
             patch.object(r, "screenshot") as shot:
            with self.assertRaisesRegex(AssertionError, "missing Download"):
                r.ui_variant("com.example", ".", "Quit", additional_labels=("Download",))
            shot.assert_not_called()
            self.assertIn("settings put system font_scale 1.0", [call.args[0] for call in shell.call_args_list])


if __name__ == "__main__":
    unittest.main()
