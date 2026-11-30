"""Check that a manifest and APK agree before anything is published. Standard library only."""
import argparse
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import relay_manifest as rm  # noqa: E402


def check(manifest_path, apk_path, expected_package=None, expected_min_sdk=None):
    try:
        with open(manifest_path, encoding="utf-8") as handle:
            manifest = json.load(handle)
    except (OSError, ValueError) as error:
        return ["manifest could not be read: %s" % type(error).__name__]
    problems = rm.validate(manifest)
    if problems:
        return problems
    if manifest["assetName"] != os.path.basename(apk_path):
        problems.append("assetName does not match the APK file name")
    if not os.path.isfile(apk_path):
        return problems + ["APK file is missing"]
    if os.path.getsize(apk_path) != manifest["sizeBytes"]:
        problems.append("sizeBytes does not match the APK")
    if rm.sha256_file(apk_path) != manifest["sha256"]:
        problems.append("sha256 does not match the APK")
    if expected_package and manifest["packageName"] != expected_package:
        problems.append("packageName is not " + expected_package)
    if expected_min_sdk and manifest["minSdk"] != expected_min_sdk:
        problems.append("minSdk is not %d" % expected_min_sdk)
    return problems


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", required=True)
    parser.add_argument("--apk", required=True)
    parser.add_argument("--package", default="com.moltrax.relaytrax")
    parser.add_argument("--min-sdk", type=int)
    args = parser.parse_args(argv)
    problems = check(args.manifest, args.apk, args.package, args.min_sdk)
    if problems:
        print("Release artifact is NOT valid:\n- " + "\n- ".join(problems), file=sys.stderr)
        return 1
    print("Release artifact is consistent.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
