"""Build the release requirement sets from Architecture/ACCEPTANCE_MATRIX.md and report what blocks a release.

Mirrors ReleaseRequirements: every ID goes into exactly one of software, hardware or release. Exit code 0 only when
every ID is a plain PASS. A qualified PASS (for example "PASS (software only)") is reported separately and never
counts as clean. Standard library only.
"""
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MATRIX = os.path.join(ROOT, "Architecture", "ACCEPTANCE_MATRIX.md")
ROW = re.compile(r"^\| (P\d\d-\d\d) \|(.*)$")
GATES = {"software": "software", "hardware": "hardware", "release": "release"}


def parse(text):
    """Return {id: (gate, status_text)}; raises ValueError on a malformed or duplicated row."""
    rows = {}
    for line in text.splitlines():
        match = ROW.match(line)
        if not match:
            continue
        cells = [c.strip() for c in match.group(2).split("|")]
        if len(cells) < 5:
            raise ValueError("malformed row for " + match.group(1))
        gate = GATES.get(cells[1].lower())
        if gate is None:
            raise ValueError("unknown gate for " + match.group(1))
        if match.group(1) in rows:
            raise ValueError("duplicate id " + match.group(1))
        rows[match.group(1)] = (gate, cells[3])
    if not rows:
        raise ValueError("no acceptance rows found")
    return rows


def requirements(rows):
    sets = {"software": set(), "hardware": set(), "release": set()}
    for id_, (gate, _) in rows.items():
        sets[gate].add(id_)
    if any(not s for s in sets.values()):
        raise ValueError("every gate needs at least one id")
    return sets


def report(rows):
    """Return (plain_pass, qualified, not_pass) as sorted id lists."""
    plain, qualified, bad = [], [], []
    for id_, (_, status) in sorted(rows.items()):
        word = status.split()[0] if status else ""
        if status == "PASS":
            plain.append(id_)
        elif word == "PASS":
            qualified.append(id_)
        else:
            bad.append((id_, word or "?"))
    return plain, qualified, bad


def main():
    with open(MATRIX, encoding="utf-8") as handle:
        rows = parse(handle.read())
    sets = requirements(rows)
    plain, qualified, bad = report(rows)
    print("software=%d hardware=%d release=%d ids=%d" % (len(sets["software"]), len(sets["hardware"]), len(sets["release"]), len(rows)))
    print("clean PASS: %d, qualified PASS: %d, not passing: %d" % (len(plain), len(qualified), len(bad)))
    for id_, status in bad:
        print("  BLOCKS %s (%s, %s)" % (id_, rows[id_][0], status))
    for id_ in qualified:
        print("  qualified %s (%s)" % (id_, rows[id_][1]))
    return 0 if not bad and not qualified else 1


if __name__ == "__main__":
    sys.exit(main())
