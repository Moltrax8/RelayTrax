"""Documentation checks (P10-07). Standard library only.

* no copy of the architecture under docs/ and no superseded v1 brief
* every relative Markdown link resolves to a file in the repository
* docs/ACCEPTANCE_EVIDENCE.md lists every acceptance ID from the matrix and links an existing evidence file
* the index copies no results (no PASS/BLOCKED/NOT_RUN words)
"""
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
LINK = re.compile(r"(?<!\!)\[[^\]]*\]\(([^)\s]+)\)")
ID = re.compile(r"^\| (P\d\d-\d\d) \|", re.M)
SKIP_DIRS = {".git", ".gradle", ".kotlin", "build", "node_modules", ".idea"}
RESULT_WORDS = re.compile(r"\b(PASS|BLOCKED|NOT_RUN|SOFTWARE_VERIFIED)\b")


def markdown_files(root):
    for base, dirs, files in os.walk(root):
        dirs[:] = [d for d in dirs if d not in SKIP_DIRS]
        for name in files:
            if name.endswith(".md"):
                yield os.path.join(base, name)


def broken_links(path, root):
    text = open(path, encoding="utf-8").read()
    text = re.sub(r"```.*?```", "", text, flags=re.S)
    problems = []
    for target in LINK.findall(text):
        if re.match(r"^[a-z][a-z0-9+.-]*:", target, re.I) or target.startswith("#"):
            continue
        relative = target.split("#", 1)[0]
        if relative and not os.path.exists(os.path.normpath(os.path.join(os.path.dirname(path), relative))):
            problems.append("%s -> %s" % (os.path.relpath(path, root), target))
    return problems


def check(root=ROOT):
    problems = []
    docs = os.path.join(root, "docs")
    for forbidden in ("ARCHITECTURE.md", "START_HERE.md", "ENGINEERING_PROTOCOL.md"):
        if os.path.exists(os.path.join(docs, forbidden)):
            problems.append("docs/%s duplicates the canonical architecture" % forbidden)
    if os.path.isdir(os.path.join(docs, "Architecture")):
        problems.append("docs/Architecture is a copy of the specification")
    for path in markdown_files(root):
        problems += ["broken link: " + p for p in broken_links(path, root)]

    matrix_path = os.path.join(root, "Architecture", "ACCEPTANCE_MATRIX.md")
    index_path = os.path.join(docs, "ACCEPTANCE_EVIDENCE.md")
    if os.path.exists(matrix_path):
        ids = set(ID.findall(open(matrix_path, encoding="utf-8").read()))
        if not os.path.exists(index_path):
            return problems + ["docs/ACCEPTANCE_EVIDENCE.md is missing"]
        index = open(index_path, encoding="utf-8").read()
        listed = set(ID.findall(index))
        problems += ["not in the evidence index: " + i for i in sorted(ids - listed)]
        problems += ["unknown id in the evidence index: " + i for i in sorted(listed - ids)]
        if RESULT_WORDS.search(index):
            problems.append("the evidence index must link to evidence, not copy results")
    return problems


def main():
    problems = check()
    if problems:
        print("Documentation check FAILED:\n- " + "\n- ".join(problems), file=sys.stderr)
        return 1
    print("Documentation check passed.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
