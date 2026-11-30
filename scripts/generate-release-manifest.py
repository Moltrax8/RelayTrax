"""Write relaytrax-release.json for a built APK. Standard library only; reads no secrets."""
import argparse
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import relay_manifest as rm  # noqa: E402


def build(args):
    with open(args.changelog_file, encoding="utf-8") as handle:
        changelog = handle.read().strip()
    return {
        "schema": 1,
        "packageName": args.package,
        "versionCode": args.version_code,
        "versionName": args.version_name,
        "minSdk": args.min_sdk,
        "assetName": os.path.basename(args.apk),
        "sizeBytes": os.path.getsize(args.apk),
        "sha256": rm.sha256_file(args.apk),
        "releasedAt": args.released_at or rm.now_utc(),
        "changelog": changelog,
    }


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", required=True)
    parser.add_argument("--package", default="com.moltrax.relaytrax")
    parser.add_argument("--version-code", type=int, required=True)
    parser.add_argument("--version-name", required=True)
    parser.add_argument("--min-sdk", type=int, default=29)
    parser.add_argument("--changelog-file", required=True)
    parser.add_argument("--released-at")
    parser.add_argument("--out", default="relaytrax-release.json")
    args = parser.parse_args(argv)

    manifest = build(args)
    problems = rm.validate(manifest)
    if problems:
        print("Refusing to write an invalid manifest:\n- " + "\n- ".join(problems), file=sys.stderr)
        return 1
    with open(args.out, "w", encoding="utf-8", newline="\n") as handle:
        json.dump(manifest, handle, indent=2, ensure_ascii=False)
        handle.write("\n")
    print("wrote", args.out)
    return 0


if __name__ == "__main__":
    sys.exit(main())
