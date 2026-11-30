import importlib.util
import json
import os
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPTS = os.path.dirname(HERE)
sys.path.insert(0, SCRIPTS)
import relay_manifest as rm  # noqa: E402


def load(name, file):
    spec = importlib.util.spec_from_file_location(name, os.path.join(SCRIPTS, file))
    if spec is None or spec.loader is None:
        raise ImportError(file)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


generate = load("generate", "generate-release-manifest.py")
verify = load("verify", "verify-release-artifact.py")


class ReleaseScriptTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.dir.cleanup)
        self.apk = os.path.join(self.dir.name, "relaytrax-1.0.1.apk")
        with open(self.apk, "wb") as handle:
            handle.write(bytes(range(256)) * 8)
        self.notes = os.path.join(self.dir.name, "notes.txt")
        with open(self.notes, "w", encoding="utf-8") as handle:
            handle.write("Fixes.\n")
        self.out = os.path.join(self.dir.name, "relaytrax-release.json")

    def run_generate(self, *extra):
        return generate.main([
            "--apk", self.apk, "--version-code", "10001", "--version-name", "1.0.1",
            "--changelog-file", self.notes, "--released-at", "2026-11-29T12:00:00Z",
            "--out", self.out, *extra,
        ])

    def read(self):
        with open(self.out, encoding="utf-8") as handle:
            return json.load(handle)

    def test_generated_manifest_has_exactly_the_agreed_fields_and_verifies(self):
        self.assertEqual(self.run_generate(), 0)
        manifest = self.read()
        self.assertEqual(tuple(manifest), rm.KEYS)
        self.assertEqual(manifest["sizeBytes"], 2048)
        self.assertEqual(manifest["sha256"], rm.sha256_file(self.apk))
        self.assertEqual(manifest["changelog"], "Fixes.")
        self.assertEqual(verify.check(self.out, self.apk), [])

    def test_generator_refuses_values_the_app_would_reject(self):
        self.assertEqual(self.run_generate("--min-sdk", "28"), 1)
        self.assertFalse(os.path.exists(self.out))
        self.assertEqual(self.run_generate("--package", "nodots"), 1)

    def test_a_changed_apk_or_wrong_name_is_caught(self):
        self.run_generate()
        with open(self.apk, "ab") as handle:
            handle.write(b"x")
        problems = verify.check(self.out, self.apk)
        self.assertTrue(any("sizeBytes" in p for p in problems))
        renamed = os.path.join(self.dir.name, "relaytrax-9.9.9.apk")
        os.replace(self.apk, renamed)
        self.assertTrue(any("assetName" in p for p in verify.check(self.out, renamed)))

    def test_same_size_tampering_is_caught_by_the_hash(self):
        self.run_generate()
        with open(self.apk, "r+b") as handle:
            handle.write(b"\xff")
        self.assertTrue(any("sha256" in p for p in verify.check(self.out, self.apk)))

    def test_validation_rejects_unknown_keys_strings_for_numbers_and_bad_values(self):
        self.run_generate()
        good = self.read()
        cases = [
            dict(good, extra="x"),
            dict(good, versionCode="10001"),
            dict(good, minSdk=28),
            dict(good, sha256="A" * 64),
            dict(good, releasedAt="yesterday"),
            dict(good, assetName="../evil.apk"),
            dict(good, changelog=""),
            dict(good, changelog="bad\x07"),
            dict(good, schema=True),
            dict(good, sizeBytes=rm.MAX_APK_BYTES + 1),
        ]
        for case in cases:
            self.assertTrue(rm.validate(case), case)
        self.assertEqual(rm.validate(good), [])
        self.assertTrue(rm.validate([]))

    def test_unreadable_or_missing_inputs_are_reported_not_raised(self):
        self.assertTrue(verify.check(os.path.join(self.dir.name, "none.json"), self.apk))
        self.run_generate()
        os.remove(self.apk)
        self.assertTrue(any("missing" in p for p in verify.check(self.out, self.apk)))

    def test_package_and_min_sdk_expectations_are_enforced(self):
        self.run_generate()
        self.assertTrue(verify.check(self.out, self.apk, expected_package="com.other.app"))
        self.assertTrue(verify.check(self.out, self.apk, expected_min_sdk=30))


if __name__ == "__main__":
    unittest.main()
