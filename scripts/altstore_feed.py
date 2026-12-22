#!/usr/bin/env python3
"""Puts one iOS release at the top of the AltStore feed, in place of an entry it already has.

  altstore_feed.py <feed.json> <app.ipa> --url <download url> --date <ISO date> --notes <file>

The version, the build number and the oldest iOS version come from the IPA itself, so the entry
always describes the file that people download.
"""
import argparse
import json
import plistlib
import re
import zipfile
from pathlib import Path


def ipa_info(ipa: Path) -> dict:
    with zipfile.ZipFile(ipa) as archive:
        plists = [name for name in archive.namelist() if re.fullmatch(r"Payload/[^/]+\.app/Info\.plist", name)]
        if len(plists) != 1:
            raise SystemExit(f"{ipa.name} holds {len(plists)} app Info.plist files, not one")
        return plistlib.loads(archive.read(plists[0]))


def feed_entry(ipa: Path, url: str, date: str, notes: str) -> dict:
    info = ipa_info(ipa)
    return {
        "downloadURL": url,
        "size": ipa.stat().st_size,
        "version": info["CFBundleShortVersionString"],
        "buildVersion": info["CFBundleVersion"],
        "date": date,
        "localizedDescription": notes,
        "minOSVersion": info["MinimumOSVersion"],
    }


def version_key(entry: dict) -> tuple:
    return tuple(int(part) for part in re.findall(r"\d+", entry["version"]))


def with_entry(feed: dict, entry: dict) -> dict:
    """The feed with [entry] in place of the same version. AltStore offers the first version."""
    app = feed["apps"][0]
    versions = [entry] + [old for old in app["versions"] if old["version"] != entry["version"]]
    app["versions"] = sorted(versions, key=version_key, reverse=True)
    return feed


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("feed", type=Path)
    parser.add_argument("ipa", type=Path)
    parser.add_argument("--url", required=True)
    parser.add_argument("--date", required=True)
    parser.add_argument("--notes", type=Path, required=True)
    args = parser.parse_args()
    feed = json.loads(args.feed.read_text(encoding="utf-8"))
    entry = feed_entry(args.ipa, args.url, args.date, args.notes.read_text(encoding="utf-8"))
    args.feed.write_text(json.dumps(with_entry(feed, entry), indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"AltStore feed: {entry['version']} ({entry['buildVersion']}), {entry['size']} bytes")


if __name__ == "__main__":
    main()
