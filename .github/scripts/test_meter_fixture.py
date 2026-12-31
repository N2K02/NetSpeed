"""Synthetic checks for the rotation test fixture. Actual pixels are still a CI requirement."""
import ast
from pathlib import Path
import time
import unittest
from unittest.mock import Mock, patch

SCRIPT = Path(__file__).with_name("meter_check.py")
PROBE = SCRIPT.parents[2] / "probe/src/main/java/dev/n2k02/probe/ProbeActivity.kt"


def scenario():
    tree = ast.parse(SCRIPT.read_text())
    selected = [item for item in tree.body if isinstance(item, ast.FunctionDef)
                and item.name in ("rotate_to", "rotated_band")]
    code = compile(ast.Module(body=selected, type_ignores=[]), str(SCRIPT), "exec")
    scope = {"time": time, "shell": Mock(), "screen": Mock(), "find_band": Mock(),
             "fail": Mock(side_effect=AssertionError("invalid fixture"))}
    exec(code, scope)
    return scope


class RotationTests(unittest.TestCase):
    def test_waits_for_real_landscape_twice(self):
        scope = scenario()
        scope["screen"].side_effect = [(1080, 2400, b""), (2400, 1080, b""), (2400, 1080, b"")]
        with patch.object(time, "sleep"):
            self.assertEqual(scope["rotate_to"](1), (2400, 1080))
        self.assertEqual(scope["screen"].call_count, 3)
        scope["shell"].assert_called_once_with("settings put system user_rotation 1")

    def test_rotation_not_observed_fails(self):
        scope = scenario()
        scope["screen"].return_value = (1080, 2400, b"")
        with patch.object(time, "monotonic", side_effect=[0, 21]), self.assertRaises(AssertionError):
            scope["rotate_to"](1)
        scope["fail"].assert_called_once()

    def test_frame_must_fit_actual_rotated_dimensions(self):
        scope = scenario()
        scope["rotate_to"] = Mock(return_value=(2400, 1080))
        scope["find_band"].return_value = (2300, 50, 2500, 100)
        with self.assertRaises(AssertionError):
            scope["rotated_band"](1)
        scope["find_band"].return_value = (2100, 50, 2300, 100)
        self.assertEqual(scope["rotated_band"](1), (2100, 50, 2300, 100))

    def test_probe_persists_latest_requested_fullscreen(self):
        code = PROBE.read_text()
        self.assertIn('savedInstanceState?.getBoolean(STATE_FULL)', code)
        self.assertIn('outState.putBoolean(STATE_FULL, full)', code)
        self.assertIn('setIntent(intent)', code)
        self.assertIn('full = intent.getBooleanExtra("full", false)', code)
        self.assertIn('if (full) controller.hide(bars)', code)


if __name__ == "__main__":
    unittest.main()
