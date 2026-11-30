"""Shared rules for relaytrax-release.json. They mirror ReleaseManifest in the app exactly."""
import hashlib
import re
from datetime import datetime, timezone

KEYS = ("schema", "packageName", "versionCode", "versionName", "minSdk",
        "assetName", "sizeBytes", "sha256", "releasedAt", "changelog")
MAX_APK_BYTES = 150 * 1024 * 1024
MAX_CHANGELOG = 4000
MIN_SDK = 29
PACKAGE = re.compile(r"^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$")
ASSET = re.compile(r"^relaytrax-[0-9A-Za-z._-]+\.apk$")
SHA256 = re.compile(r"^[0-9a-f]{64}$")
TIME = re.compile(r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z$")


def sha256_file(path):
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for block in iter(lambda: handle.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def _is_int(value):
    return isinstance(value, int) and not isinstance(value, bool)


def validate(manifest):
    """Return a list of problems; an empty list means the manifest is acceptable."""
    if not isinstance(manifest, dict):
        return ["manifest must be a JSON object"]
    problems = []
    if set(manifest) != set(KEYS):
        problems.append("keys must be exactly: " + ", ".join(KEYS))
        return problems
    if manifest["schema"] != 1 or not _is_int(manifest["schema"]):
        problems.append("schema must be the number 1")
    if not isinstance(manifest["packageName"], str) or not PACKAGE.match(manifest["packageName"]):
        problems.append("packageName is not a dotted package name")
    if not _is_int(manifest["versionCode"]) or manifest["versionCode"] < 1:
        problems.append("versionCode must be a positive number")
    name = manifest["versionName"]
    if not isinstance(name, str) or not 1 <= len(name) <= 64:
        problems.append("versionName must be 1 to 64 characters")
    if not _is_int(manifest["minSdk"]) or manifest["minSdk"] < MIN_SDK:
        problems.append("minSdk must be a number of at least %d" % MIN_SDK)
    if not isinstance(manifest["assetName"], str) or not ASSET.match(manifest["assetName"]):
        problems.append("assetName must look like relaytrax-<version>.apk")
    size = manifest["sizeBytes"]
    if not _is_int(size) or not 1 <= size <= MAX_APK_BYTES:
        problems.append("sizeBytes is outside the allowed range")
    if not isinstance(manifest["sha256"], str) or not SHA256.match(manifest["sha256"]):
        problems.append("sha256 must be 64 lowercase hex characters")
    if not isinstance(manifest["releasedAt"], str) or not TIME.match(manifest["releasedAt"]):
        problems.append("releasedAt must be UTC like 2026-11-29T12:00:00Z")
    notes = manifest["changelog"]
    if not isinstance(notes, str) or not 1 <= len(notes) <= MAX_CHANGELOG:
        problems.append("changelog must be 1 to %d characters" % MAX_CHANGELOG)
    elif any(ord(c) < 32 and c not in "\n\r\t" for c in notes):
        problems.append("changelog contains control characters")
    return problems


def now_utc():
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
