"""P10-04, P10-05, P10-07: secret scanner, workflow permissions and signing, documentation checks."""
import importlib.util
import os
import re
import tempfile
import unittest

SCRIPTS = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ROOT = os.path.dirname(SCRIPTS)
WORKFLOWS = os.path.join(ROOT, ".github", "workflows")


def load(name, file):
    spec = importlib.util.spec_from_file_location(name, os.path.join(SCRIPTS, file))
    if spec is None or spec.loader is None:
        raise ImportError(file)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


scan = load("scan", "scan-secrets.py")
docs = load("docs", "check-docs.py")


def workflow(name):
    with open(os.path.join(WORKFLOWS, name), encoding="utf-8") as handle:
        return handle.read()


class SecretScannerTest(unittest.TestCase):
    def test_a_token_shaped_value_is_found_without_printing_it(self):
        token = "987654321:" + "A" * 35
        findings = scan.scan_text("x = %s\n" % token, "file.kt")
        self.assertEqual(findings, ["file.kt:1 [telegram-bot-token]"])
        self.assertNotIn(token, " ".join(findings))

    def test_keys_and_assigned_secrets_are_found(self):
        self.assertTrue(scan.scan_text("-----BEGIN " + "PRIVATE KEY-----", "k"))
        self.assertTrue(scan.scan_text("password = " + '"' + "correct-horse-battery" + '"', "k"))
        self.assertTrue(scan.scan_text("AKIA" + "ABCDEFGHIJKLMNOP", "k"))

    def test_ordinary_code_and_placeholders_are_not_flagged(self):
        for line in ('val token = tokens.currentGeneration()', 'password = "${env}"', "RELAY_KEYSTORE_PASSWORD: ${{ secrets.X }}"):
            self.assertEqual(scan.scan_text(line, "f"), [], line)

    def test_the_repository_working_tree_is_clean(self):
        self.assertEqual(scan.scan_tree(ROOT), [])


class WorkflowPolicyTest(unittest.TestCase):
    def test_every_action_is_pinned_to_a_full_commit_sha(self):
        for name in ("ci.yml", "release.yml"):
            for ref in re.findall(r"^\s*-?\s*uses:\s*(\S+)", workflow(name), re.M):
                self.assertRegex(ref, r"@[0-9a-f]{40}$", "%s: %s" % (name, ref))

    def test_ci_is_read_only_has_no_secrets_and_never_uses_pull_request_target(self):
        ci = workflow("ci.yml")
        self.assertRegex(ci, r"(?m)^permissions:\n  contents: read\n")
        self.assertNotIn("secrets.", ci)
        self.assertNotIn("pull_request_target", ci)
        self.assertNotIn("contents: write", ci)
        self.assertIn("fetch-depth: 0", ci)
        self.assertIn("retention-days: 7", ci)
        self.assertIn("git diff --exit-code -- core/data/schemas", ci)
        self.assertIn("gitleaks", ci)

    def test_the_ci_secret_scan_checks_the_binary_download_and_covers_history(self):
        ci = workflow("ci.yml")
        self.assertIn("sha256sum --check", ci)
        self.assertIn('gitleaks" dir', ci)
        self.assertIn('gitleaks" git', ci)

    def test_release_is_write_scoped_to_one_protected_job_only(self):
        release = workflow("release.yml")
        self.assertRegex(release, r"(?m)^permissions:\n  contents: read\n")
        self.assertEqual(release.count("contents: write"), 1)
        self.assertIn("environment: release", release)
        self.assertRegex(release, r"tags: \[\"v\*\"\]")
        self.assertIn("workflow_dispatch", release)

    def test_release_uses_every_signing_secret_and_never_at_job_level(self):
        release = workflow("release.yml")
        for name in ("RELAY_KEYSTORE_BASE64", "RELAY_KEYSTORE_PASSWORD", "RELAY_KEY_ALIAS", "RELAY_KEY_PASSWORD", "RELAY_RELEASE_CERT_SHA256"):
            self.assertIn("secrets.%s" % name, release)
        job_header = release.split("steps:", 1)[0]
        self.assertNotIn("secrets.", job_header)
        self.assertNotRegex(release, r"(?m)^\s*(echo|printf)[^\n]*\$\{\{\s*secrets\.")
        self.assertNotIn("set -x", release)

    def test_release_fails_closed_verifies_the_signer_and_rechecks_what_was_published(self):
        release = workflow("release.yml")
        self.assertIn("RELAY_REQUIRE_SIGNING", release)
        self.assertIn("is not set in the release environment", release)
        self.assertEqual(release.count("check-apk-signer.py"), 2)
        self.assertEqual(release.count("verify-release-artifact.py"), 2)
        self.assertIn("gh release download", release)
        self.assertIn("rm -f", release)
        self.assertIn("--verify-tag", release)

    def test_no_bot_token_exists_in_any_workflow(self):
        for name in os.listdir(WORKFLOWS):
            self.assertNotRegex(workflow(name).lower(), r"bot[_-]?token|telegram")


try:
    import yaml  # PyYAML is optional; without it the regex checks above still run
except ImportError:
    yaml = None


@unittest.skipIf(yaml is None, "PyYAML is not installed")
class WorkflowSyntaxTest(unittest.TestCase):
    def load(self, name):
        if yaml is None:
            self.skipTest("PyYAML is not installed")
        return yaml.safe_load(workflow(name))

    def test_both_workflows_are_valid_yaml_with_the_intended_permissions(self):
        ci, release = self.load("ci.yml"), self.load("release.yml")
        self.assertEqual(ci["permissions"], {"contents": "read"})
        self.assertEqual(release["permissions"], {"contents": "read"})
        self.assertIsNone(ci["jobs"]["build"].get("permissions"))
        self.assertEqual(release["jobs"]["release"]["permissions"], {"contents": "write"})
        self.assertEqual(release["jobs"]["release"]["environment"], "release")

    def test_every_step_runs_or_uses_exactly_one_thing_and_no_job_env_holds_a_secret(self):
        for name in ("ci.yml", "release.yml"):
            for job in self.load(name)["jobs"].values():
                for step in job["steps"]:
                    self.assertTrue(("uses" in step) != ("run" in step), step.get("name"))
                self.assertFalse(any("secrets." in str(v) for v in job.get("env", {}).values()))


class DocumentationPolicyTest(unittest.TestCase):
    def test_the_repository_documentation_passes_every_check(self):
        self.assertEqual(docs.check(ROOT), [])

    def test_a_duplicated_architecture_document_and_broken_link_are_reported(self):
        with tempfile.TemporaryDirectory() as root:
            os.makedirs(os.path.join(root, "docs"))
            open(os.path.join(root, "docs", "ARCHITECTURE.md"), "w").write("copy")
            open(os.path.join(root, "README.md"), "w").write("[x](missing.md)")
            problems = docs.check(root)
        self.assertTrue(any("duplicates" in p for p in problems))
        self.assertTrue(any("broken link" in p for p in problems))

    def test_the_licence_is_the_unmodified_polyform_text(self):
        with open(os.path.join(ROOT, "LICENSE"), encoding="utf-8", newline="") as handle:
            text = handle.read()
        self.assertTrue(text.startswith("# PolyForm Noncommercial License 1.0.0"))
        self.assertEqual(len(text.encode("utf-8")), 4563)
        self.assertIn("PolyForm-Noncommercial-1.0.0", open(os.path.join(ROOT, "NOTICE"), encoding="utf-8").read())


if __name__ == "__main__":
    unittest.main()
