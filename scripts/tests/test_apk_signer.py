import importlib.util
import os
import unittest

SCRIPTS = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
spec = importlib.util.spec_from_file_location("signer", os.path.join(SCRIPTS, "check-apk-signer.py"))
if spec is None or spec.loader is None:
    raise ImportError("check-apk-signer.py")
signer = importlib.util.module_from_spec(spec)
spec.loader.exec_module(signer)

A = "a1" * 32
B = "b2" * 32


def report(*digests):
    return "".join("Signer #%d certificate SHA-256 digest: %s\n" % (i + 1, d) for i, d in enumerate(digests))


class ApkSignerCheckTest(unittest.TestCase):
    def test_an_expected_signer_passes_regardless_of_case_and_spacing(self):
        self.assertEqual(signer.check(report(A.upper()), " %s " % A), [])

    def test_a_set_of_two_signers_both_expected_passes(self):
        self.assertEqual(signer.check(report(A, B), "%s,%s" % (A, B)), [])

    def test_an_unexpected_signer_fails_even_when_another_is_expected(self):
        self.assertTrue(signer.check(report(A, B), A))

    def test_an_unsigned_apk_with_no_certificates_fails(self):
        self.assertTrue(signer.check("Verifies\n", A))

    def test_a_missing_or_malformed_expected_list_is_refused_not_ignored(self):
        for bad in (None, "", "   ", "xyz", A[:-1], ",".join([A] * 9)):
            with self.assertRaises(ValueError):
                signer.check(report(A), bad)

    def test_the_failure_never_prints_the_certificate_values(self):
        message = " ".join(signer.check(report(B), A))
        self.assertNotIn(B, message)
        self.assertNotIn(A, message)


if __name__ == "__main__":
    unittest.main()
