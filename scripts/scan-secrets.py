"""Local secret scan of the working tree and, optionally, the whole git history. Standard library only.

A fallback for machines without gitleaks (CI runs the pinned gitleaks as well). Findings are reported as
file, line and rule name only: the matched text is never printed.
"""
import os
import re
import subprocess
import sys

RULES = {
    "telegram-bot-token": re.compile(r"\b\d{8,10}:[A-Za-z0-9_-]{35}\b"),
    "private-key-block": re.compile(r"-----BEGIN (?:RSA |EC |DSA |OPENSSH |PGP )?PRIVATE KEY"),
    "github-token": re.compile(r"\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{36,}\b|\bgithub_pat_[A-Za-z0-9_]{50,}\b"),
    "aws-access-key": re.compile(r"\bAKIA[0-9A-Z]{16}\b"),
    "assigned-secret": re.compile(
        r"(?i)\b(?:password|passwd|secret|api[_-]?key|token)\b\s*[:=]\s*[\"'][^\"'\s$\{]{12,}[\"']"),
}
# Telegram's documentation uses the bot id 123456789 in every example; the tests use it for obviously fake tokens.
FAKE_FIXTURE_IDS = ('"123456789:', "'123456789:", " 123456789:")
SKIP_DIRS = {".git", ".gradle", ".kotlin", "build", ".idea"}
SKIP_SUFFIXES = (".png", ".jpg", ".jar", ".class", ".apk", ".zip", ".keystore", ".jks", ".webp", ".ttf")


def scan_text(text, label):
    findings = []
    for number, line in enumerate(text.splitlines(), 1):
        if any(fake in line for fake in FAKE_FIXTURE_IDS):
            continue
        for name, pattern in RULES.items():
            if pattern.search(line):
                findings.append("%s:%d [%s]" % (label, number, name))
    return findings


def scan_tree(root):
    findings = []
    for base, dirs, files in os.walk(root):
        dirs[:] = [d for d in dirs if d not in SKIP_DIRS]
        for name in files:
            if name.endswith(SKIP_SUFFIXES):
                continue
            path = os.path.join(base, name)
            try:
                with open(path, encoding="utf-8") as handle:
                    findings += scan_text(handle.read(), os.path.relpath(path, root))
            except (UnicodeDecodeError, OSError):
                continue
    return findings


def scan_history(root):
    log = subprocess.run(
        ["git", "-C", root, "log", "--all", "-p", "--no-color", "--format=commit %h"],
        capture_output=True, text=True, encoding="utf-8", errors="replace", check=True,
    ).stdout
    findings, commit = [], "?"
    for line in log.splitlines():
        if line.startswith("commit "):
            commit = line.split()[1]
        elif line.startswith("+") and not line.startswith("+++"):
            if any(fake in line for fake in FAKE_FIXTURE_IDS):
                continue
            for name, pattern in RULES.items():
                if pattern.search(line):
                    findings.append("history %s [%s]" % (commit, name))
    return sorted(set(findings))


def main(argv):
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    findings = scan_tree(root)
    if "--history" in argv:
        findings += scan_history(root)
    if findings:
        print("Possible secrets found (matched text withheld):\n- " + "\n- ".join(findings), file=sys.stderr)
        return 1
    print("No secrets found in the working tree%s." % (" or history" if "--history" in argv else ""))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
