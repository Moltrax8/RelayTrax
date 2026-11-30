"""Compare the signing certificates `apksigner verify --print-certs` reports with the expected set.

Usage: apksigner verify --print-certs app.apk | python check-apk-signer.py "<hash>[,<hash>...]"
Standard library only. Exits non-zero unless every certificate is expected and at least one exists.
"""
import re
import sys

# apksigner prints "Signer #1 certificate ..." for v1 and "V2 Signer: certificate ..." (V3, V4 alike) for newer schemes.
DIGEST = re.compile(r"(?:Signer #\d+|V\d+ Signer:?) certificate SHA-256 digest:\s*([0-9a-fA-F]{64})")
HASH = re.compile(r"^[0-9a-f]{64}$")


def parse_expected(raw):
    entries = [e.strip().lower() for e in (raw or "").split(",") if e.strip()]
    if not 1 <= len(entries) <= 8 or not all(HASH.match(e) for e in entries):
        raise ValueError("expected signer list must be one to eight 64-character SHA-256 values")
    return set(entries)


def actual_signers(report):
    return {m.lower() for m in DIGEST.findall(report)}


def check(report, expected_raw):
    expected = parse_expected(expected_raw)
    actual = actual_signers(report)
    if not actual:
        return ["no signing certificate was reported (is the APK unsigned?)"]
    unexpected = actual - expected
    return ["unexpected signer certificate(s): %d" % len(unexpected)] if unexpected else []


def main(argv):
    if len(argv) != 2:
        print("usage: check-apk-signer.py <expected-sha256-list>", file=sys.stderr)
        return 2
    try:
        problems = check(sys.stdin.read(), argv[1])
    except ValueError as error:
        print(str(error), file=sys.stderr)
        return 2
    if problems:
        print("Signer check FAILED: " + "; ".join(problems), file=sys.stderr)
        return 1
    print("Signer check passed.")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
