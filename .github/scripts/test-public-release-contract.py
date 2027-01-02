#!/usr/bin/env python3
"""Guard the public release contract without Android builds or credentials."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]
VERIFIED_EXP = "0.1.0-exp-3de2e7f2c331"
VERIFIED_SHA = "e43e422e92539bf870eb2dd0bd4e2c20a121e082e5e4bb79f49e06c5e6b4451f"
CORE_PIN = "0.1.0-exp-504f687a4a62"
CORE_SHA = "e2e1f938e16e81935f5ccb5c806e668531d63beed0df3abc8ba0ce0b1539f66a"

def allowed_updater(version, minimum):
    return version == VERIFIED_EXP or (
        re.fullmatch(r"\d+(?:\.\d+){2,}", version) is not None and
        tuple(map(int, version.split("."))) >= minimum
    )

def declared_updater_pins(build):
    return re.findall(r'implementation\("dev\.n2k02:updater:([^"]+)"\)', build)

class PublicReleaseContract(unittest.TestCase):
    def test_only_verified_experiment_can_bypass_numeric_floor(self):
        self.assertTrue(allowed_updater(VERIFIED_EXP, (0, 1, 54)))
        self.assertTrue(allowed_updater("0.1.54", (0, 1, 54)))
        self.assertTrue(allowed_updater("0.2.0", (0, 1, 54)))
        for bad in ("0.1.0-exp-5c8914a486bb", "0.1.0-exp-c34ddeea1260", "0.1.0-exp-a75ac468a5bf", "0.1.53", "0.1.0", "0.1.0-exp-15094e780544", "0.1.0-exp-a75ac468a5be",
                    "0.1.0-exp-3de2e7f2c331-SNAPSHOT", "0.1.+", "latest.release", ""):
            self.assertFalse(allowed_updater(bad, (0, 1, 54)), bad)

    def test_token_free_source(self):
        for p in (ROOT / '.github/workflows').glob('*.yml'):
            source = p.read_text()
            self.assertNotIn('secrets.ANDROID_DISTRIBUTION_TOKEN', source, str(p))
            self.assertNotIn('publish-distribution.sh', source, str(p))
        self.assertFalse((ROOT / '.github/scripts/publish-distribution.sh').exists())

    def test_runtime_uses_public_release_adapter(self):
        build = (ROOT / 'app/build.gradle.kts').read_text()
        versions = declared_updater_pins(build)
        self.assertEqual(len(versions), 1)
        self.assertTrue(all(allowed_updater(v, (0, 1, 34)) for v in versions))
        if VERIFIED_EXP in versions:
            self.assertIn(VERIFIED_SHA, build)
            self.assertIn(CORE_PIN, build)
            self.assertIn(CORE_SHA, build)
            self.assertIn('dependsOn(verifyUpdaterArtifact, verifyNetworkCoreArtifact)', build)
            self.assertIn('requested.version == networkCoreVersion', build)
            self.assertIn('if (name.endsWith("RuntimeClasspath"))', build)
            self.assertIn('libn2k02_updater_metadata.so") == null', build)
            self.assertIn('selected.none { it.group == "dev.rikka.shizuku" }', build)
        for p in (ROOT / 'app/src').rglob('*.kt'):
            if '/test/' not in str(p):
                self.assertNotIn('publishedSource = PublishedUpdateSource(', p.read_text(), str(p))

    def test_stable_has_one_automatic_trigger(self):
        build = (ROOT / '.github/workflows/build.yml').read_text()
        events = re.search(r'(?m)^on:\n((?:[ \t].*\n)+)', build).group(1)
        self.assertEqual(
            set(re.findall(r'(?m)^  (\w+):', events)),
            {'push', 'pull_request', 'workflow_dispatch'},
        )
        self.assertRegex(events, r'(?m)^  push:\n    branches: \[\s*main\s*\]$')
        self.assertRegex(
            events, r'(?m)^    types: \[opened, synchronize, reopened\]$'
        )
        self.assertNotIn('pull_request_target', build)
        self.assertIn(
            "github.event_name != 'pull_request' || "
            "github.event.pull_request.head.repo.full_name == github.repository",
            build,
        )

    def test_dependabot_cannot_enter_signing_lane(self):
        build = (ROOT / '.github/workflows/build.yml').read_text()
        self.assertRegex(build, r"(?m)^permissions:\n  contents: read$")
        self.assertRegex(build, r"(?m)^    permissions:\n      contents: write$")
        condition = re.search(r"(?m)^    if: >-\n((?:^      .*\n)+)", build)
        self.assertIsNotNone(condition)
        self.assertEqual(
            ' '.join(condition.group(1).split()),
            "github.event_name != 'pull_request' || "
            "github.event.pull_request.head.repo.full_name == github.repository && "
            "github.actor != 'dependabot[bot]' && "
            "github.event.pull_request.user.login != 'dependabot[bot]' && "
            "!startsWith(github.event.pull_request.head.ref, 'dependabot/')",
        )
        self.assertIn(
            "- name: Publish signed experimental APK to source PR release\n"
            "        if: github.event_name == 'pull_request'",
            build,
        )
        validation = (ROOT / '.github/workflows/validate-pr.yml').read_text()
        self.assertIn('pull_request:', validation)
        self.assertIn('contents: read', validation)
        self.assertNotIn('contents: write', validation)
        self.assertNotIn('SIGNING_PASSPHRASE', validation)
        self.assertNotIn('apksigner', validation)
        for task in ('testDebugUnitTest', 'lintDebug', 'assembleDebug'):
            self.assertIn(task, validation)

    def test_both_channels_keep_real_version_metadata(self):
        workflows = [p.read_text() for p in (ROOT / '.github/workflows').glob('*.yml')]
        publishers = [t for t in workflows if '--notes-file release-notes.md' in t or 'body_path: release-notes.md' in t]
        self.assertTrue(publishers)
        for t in publishers:
            self.assertIn('Version code:', t)
            self.assertIn('--prerelease', t)
            self.assertIn('--latest=false', t)
            self.assertRegex(t, r'(make_latest: true|--latest[)\s])')

class CuratedNotesContract(unittest.TestCase):
    def test_both_channels_are_curated_and_select_distinct_deltas(self):
        from release_notes import parse_notes, render
        text=(ROOT / "RELEASE_NOTES.md").read_text()
        notes=parse_notes(text)
        self.assertNotEqual(notes["Experimental"][1],notes["Stable"][1])
        for channel in ("Experimental","Stable"):
            base,bullets=notes[channel]
            self.assertEqual(render(text,channel,base).splitlines(),bullets)
            with self.assertRaises(ValueError):
                render(text,channel,"none" if base!="none" else "v0.0")
        pipeline=(ROOT / ".github/workflows/build.yml").read_text()
        self.assertIn('release_notes.py "$channel" "$prev"',pipeline)
        self.assertNotIn("git log --no-merges --pretty=",pipeline)
        self.assertIn("### What's new",pipeline)

    def test_invalid_unbounded_or_commit_dump_rejected(self):
        from release_notes import parse_notes
        valid=(ROOT / "RELEASE_NOTES.md").read_text()
        for corrupted in (valid+"\n- raw commit text", valid.replace("## Stable","## Experimental"),
                          valid+"\n- Changed: 0123456789abcdef", valid+"\n- Added: "+"x"*200):
            with self.assertRaises(ValueError): parse_notes(corrupted)

if __name__ == '__main__':
    unittest.main()
