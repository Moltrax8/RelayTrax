import importlib.util
import os
import unittest

SCRIPTS = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
spec = importlib.util.spec_from_file_location("readiness", os.path.join(SCRIPTS, "release-readiness.py"))
if spec is None or spec.loader is None:
    raise ImportError("release-readiness.py")
readiness = importlib.util.module_from_spec(spec)
spec.loader.exec_module(readiness)

SAMPLE = """\
| ID | What | Gate | Phase | Status | Evidence |
|---|---|---|---|---|---|
| P01-01 | a | Software | [p](x) | PASS | [e](y) |
| P01-02 | b | Software | [p](x) | PASS (software only) | [e](y) |
| P01-04 | c | Hardware | [p](x) | BLOCKED | [e](y) |
| P11-06 | d | Release | [p](x) | NOT_RUN | — |
"""


class ReleaseReadinessTest(unittest.TestCase):
    def test_every_id_lands_in_exactly_one_gate_set(self):
        sets = readiness.requirements(readiness.parse(SAMPLE))
        self.assertEqual(sets["software"], {"P01-01", "P01-02"})
        self.assertEqual(sets["hardware"], {"P01-04"})
        self.assertEqual(sets["release"], {"P11-06"})
        self.assertEqual(len(set().union(*sets.values())), 4)

    def test_a_qualified_pass_is_never_counted_as_clean(self):
        plain, qualified, bad = readiness.report(readiness.parse(SAMPLE))
        self.assertEqual(plain, ["P01-01"])
        self.assertEqual(qualified, ["P01-02"])
        self.assertEqual(bad, [("P01-04", "BLOCKED"), ("P11-06", "NOT_RUN")])

    def test_duplicate_unknown_gate_and_empty_inputs_are_rejected(self):
        with self.assertRaises(ValueError):
            readiness.parse(SAMPLE + "| P01-01 | dup | Software | [p](x) | PASS | e |\n")
        with self.assertRaises(ValueError):
            readiness.parse("| P01-01 | a | Mystery | [p](x) | PASS | e |\n")
        with self.assertRaises(ValueError):
            readiness.parse("no table here")
        with self.assertRaises(ValueError):
            readiness.requirements(readiness.parse("| P01-01 | a | Software | [p](x) | PASS | e |\n"))

    def test_the_real_matrix_parses_with_disjoint_non_empty_sets(self):
        with open(readiness.MATRIX, encoding="utf-8") as handle:
            rows = readiness.parse(handle.read())
        sets = readiness.requirements(rows)
        self.assertEqual(sum(len(s) for s in sets.values()), len(rows))


if __name__ == "__main__":
    unittest.main()
