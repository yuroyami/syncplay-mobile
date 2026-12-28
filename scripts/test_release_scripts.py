"""Tests for the release scripts. Run: python3 -B -m unittest discover -s scripts -p 'test_*.py'

They build their own SDK folders and APKs in a temporary folder and need no Android SDK.
"""
import argparse
import io
import json
import os
import plistlib
import struct
import subprocess
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest import mock

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))
import altstore_feed  # noqa: E402
import android_release  # noqa: E402
import apk_api_check  # noqa: E402
import deploy_web  # noqa: E402
import licences  # noqa: E402


def make_build_tools(sdk: Path, name: str, tools: bool = True) -> None:
    folder = sdk / "build-tools" / name
    folder.mkdir(parents=True)
    if tools:
        for tool in apk_api_check.BUILD_TOOLS_NEEDED:
            (folder / tool).write_text("")


def make_platform(sdk: Path, name: str) -> None:
    data = sdk / "platforms" / name / "data"
    data.mkdir(parents=True)
    (data / "api-versions.xml").write_text("<api/>")


class BuildToolsChoiceTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.sdk = Path(self.tmp.name)
        make_build_tools(self.sdk, "36.1.0")
        make_build_tools(self.sdk, "37.0.0")
        make_build_tools(self.sdk, "37.0.0-rc1")
        make_build_tools(self.sdk, "38.0.0", tools=False)
        # The marker file that the toolchain leaves next to a package it installed (#166).
        (self.sdk / "build-tools" / "c795cfd7b8-build-tools_r37_linux.zip.flag").write_text("x")
        (self.sdk / "build-tools" / ".DS_Store").write_text("x")

    def tearDown(self):
        self.tmp.cleanup()

    def test_a_marker_file_never_wins(self):
        self.assertEqual(Path(apk_api_check.build_tools_dir(str(self.sdk))).name, "37.0.0")

    def test_a_release_ranks_above_its_candidate(self):
        self.assertEqual(Path(apk_api_check.build_tools_dir(str(self.sdk), "39.0.0")).name, "37.0.0")

    def test_the_pinned_version_wins_over_a_newer_one(self):
        make_build_tools(self.sdk, "38.0.1")
        self.assertEqual(Path(apk_api_check.build_tools_dir(str(self.sdk), "37.0.0")).name, "37.0.0")
        self.assertEqual(Path(apk_api_check.build_tools_dir(str(self.sdk))).name, "38.0.1")

    def test_no_usable_folder_names_what_was_found(self):
        with tempfile.TemporaryDirectory() as empty:
            (Path(empty) / "build-tools").mkdir()
            (Path(empty) / "build-tools" / "a.flag").write_text("x")
            with self.assertRaises(SystemExit) as raised:
                apk_api_check.build_tools_dir(empty)
            self.assertIn("a.flag", str(raised.exception))

    def test_both_scripts_pick_the_same_folder(self):
        make_build_tools(self.sdk, "38.0.1")
        with mock.patch.dict(os.environ, {"ANDROID_HOME": str(self.sdk)}):
            tool = android_release.build_tool("aapt2")
        self.assertEqual(tool.parent.name, android_release.pinned_build_tools())
        self.assertEqual(tool.parent, Path(apk_api_check.build_tools_dir(str(self.sdk), android_release.pinned_build_tools())))


class PlatformChoiceTest(unittest.TestCase):
    def test_the_pinned_platform_wins_and_marker_files_are_ignored(self):
        with tempfile.TemporaryDirectory() as tmp:
            sdk = Path(tmp)
            make_platform(sdk, "android-37.2")
            make_platform(sdk, "android-38")
            (sdk / "platforms" / "77df5925e0-platform-37.2_r02.zip.flag").write_text("x")
            self.assertEqual(Path(apk_api_check.platform_dir(tmp, "android-37.2")).name, "android-37.2")
            self.assertEqual(Path(apk_api_check.platform_dir(tmp)).name, "android-38")

    def test_the_pinned_platform_matches_compile_sdk(self):
        self.assertEqual(android_release.pinned_platform(), "android-37.2")


class KotlinRetryTest(unittest.TestCase):
    def run_with(self, outputs):
        results = [subprocess.CompletedProcess([], code, stdout=out) for code, out in outputs]
        with mock.patch.object(android_release.subprocess, "run", side_effect=results) as run, \
                mock.patch.object(android_release.time, "sleep") as sleep, \
                mock.patch("builtins.print"):
            try:
                android_release.kotlin("build")
                failed = False
            except SystemExit:
                failed = True
        return run.call_count, sleep.call_count, failed

    def test_a_download_failure_is_tried_again(self):
        calls, sleeps, failed = self.run_with([
            (1, "Unable to download https://repo.maven.apache.org/x.klib: Unexpected response code 403"),
            (1, "java.net.SocketTimeoutException: timed out"),
            (0, "ok"),
        ])
        self.assertEqual((calls, sleeps, failed), (3, 2, False))

    def test_a_compile_error_fails_at_once(self):
        calls, sleeps, failed = self.run_with([(1, "e: Unresolved reference 'foo'")])
        self.assertEqual((calls, sleeps, failed), (1, 0, True))

    def test_three_download_failures_stop_the_build(self):
        calls, _, failed = self.run_with([(1, "Connection reset")] * 3)
        self.assertEqual((calls, failed), (3, True))


class AbiTest(unittest.TestCase):
    def test_abi_filters_drop_x86(self):
        abis = android_release.release_abis()
        self.assertEqual(sorted(abis), ["arm64-v8a", "armeabi-v7a", "x86_64"])
        self.assertNotIn("x86", abis)

    def make_apk(self, path: Path, abis: list[str]) -> None:
        with zipfile.ZipFile(path, "w") as zf:
            zf.writestr(zipfile.ZipInfo("AndroidManifest.xml"), b"manifest", zipfile.ZIP_STORED)
            zf.writestr(zipfile.ZipInfo("classes.dex"), b"dex" * 5000, zipfile.ZIP_DEFLATED)
            for abi in abis:
                zf.writestr(zipfile.ZipInfo(f"lib/{abi}/libapp.so"), abi.encode() * 300, zipfile.ZIP_STORED)
                zf.writestr(zipfile.ZipInfo(f"lib/{abi}/libmpv.so"), b"mpv", zipfile.ZIP_STORED)

    def test_the_exo_only_apk_holds_every_abi_is_aligned_and_reproducible(self):
        abis = ["arm64-v8a", "armeabi-v7a", "x86_64"]
        with tempfile.TemporaryDirectory() as tmp:
            source = Path(tmp) / "in.apk"
            self.make_apk(source, abis)
            originals = {f"lib/{abi}/libapp.so": abi.encode() * 300 for abi in abis}
            with mock.patch.object(android_release, "merged_libraries", return_value=originals), \
                    mock.patch.object(android_release, "revision_record", return_value=None):
                first, second = Path(tmp) / "a.apk", Path(tmp) / "b.apk"
                android_release.strip_libraries(source, first)
                android_release.strip_libraries(source, second)
            self.assertEqual(first.read_bytes(), second.read_bytes())
            with zipfile.ZipFile(first) as zf, zipfile.ZipFile(source) as original:
                # The player library libmpv.so is gone, and the library of every ABI stays.
                self.assertEqual(sorted(n for n in zf.namelist() if n.startswith("lib/")), sorted(originals))
                raw = first.read_bytes()
                for name in originals:
                    library = zf.getinfo(name)
                    # The local header holds its own name and extra lengths at bytes 26 and 28.
                    name_length, extra_length = struct.unpack_from("<HH", raw, library.header_offset + 26)
                    data_start = library.header_offset + 30 + name_length + extra_length
                    self.assertEqual(data_start % android_release.LIBRARY_ALIGNMENT, 0)
                # The compressed dex is copied, not compressed again.
                self.assertEqual(zf.getinfo("classes.dex").compress_size, original.getinfo("classes.dex").compress_size)


class StaleFileTest(unittest.TestCase):
    def test_remove_stale_deletes_only_matching_files(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "out").mkdir()
            (root / "out" / "old-release.apk").write_text("x")
            (root / "out" / "keep.txt").write_text("x")
            with mock.patch.object(android_release, "ROOT", root):
                android_release.remove_stale("out/*.apk")
            self.assertEqual(sorted(p.name for p in (root / "out").iterdir()), ["keep.txt"])


class ResolverCheckTest(unittest.TestCase):
    """Only the exoOnly APK may hold the media resolver."""

    def make_archive(self, path: Path, entries: dict) -> None:
        with zipfile.ZipFile(path, "w") as zf:
            for name, content in entries.items():
                zf.writestr(zipfile.ZipInfo(name), content, zipfile.ZIP_DEFLATED)

    def test_a_clean_archive_passes(self):
        with tempfile.TemporaryDirectory() as tmp:
            apk = Path(tmp) / "full.apk"
            self.make_archive(apk, {
                "classes.dex": b"Lapp/player/resolver/MediaResolver;" * 100,
                "res/a.xml": b"Plays page links from supported sites.",
                "META-INF/licenses/kiteplayer-audioviz/soundcloud-visualizer-LICENSE.txt": b"soundcloud",
            })
            self.assertEqual(android_release.resolver_hits(apk), [])
            with mock.patch("builtins.print"):
                android_release.check_no_resolver(apk)

    def test_a_marker_in_compressed_content_or_in_a_name_fails(self):
        with tempfile.TemporaryDirectory() as tmp:
            apk = Path(tmp) / "full.apk"
            self.make_archive(apk, {
                "classes2.dex": b"x" * 5000 + b"Lorg/schabi/newpipe/extractor/NewPipe;" + b"x" * 5000,
                "org/mozilla/javascript/resources/Messages.properties": b"",
                "base/dex/classes3.dex": b"https://youtu.be/",
            })
            with zipfile.ZipFile(apk) as zf:
                self.assertLess(zf.getinfo("classes2.dex").compress_size, 1000)
            hits = android_release.resolver_hits(apk)
            self.assertIn("classes2.dex: org/schabi/newpipe", hits)
            self.assertIn("classes2.dex: NewPipe", hits)
            self.assertIn("org/mozilla/javascript/resources/Messages.properties: org/mozilla/javascript", hits)
            self.assertIn("base/dex/classes3.dex: youtu.be", hits)
            with self.assertRaises(SystemExit) as raised:
                android_release.check_no_resolver(apk)
            self.assertIn("full.apk", str(raised.exception))
            self.assertIn("classes2.dex: org/schabi/newpipe", str(raised.exception))

    def test_a_page_host_counts_only_in_a_dex_file(self):
        with tempfile.TemporaryDirectory() as tmp:
            apk = Path(tmp) / "full.apk"
            self.make_archive(apk, {
                "lib/arm64-v8a/libmpv.so": b"https://youtu.be/",
                "assets/PublicSuffixDatabase.list": b"withyoutube.com",
                "classes2.dex": b"m.youtube.com",
            })
            self.assertEqual(android_release.resolver_hits(apk), ["classes2.dex: youtube.com"])

    def test_a_site_name_of_the_settings_page_counts(self):
        with tempfile.TemporaryDirectory() as tmp:
            apk = Path(tmp) / "full.apk"
            self.make_archive(apk, {"classes.dex": b"YT, SoundCloud, PeerTube, Bandcamp and media.ccc.de."})
            self.assertEqual(
                android_release.resolver_hits(apk),
                [f"classes.dex: {name}" for name in ("SoundCloud", "PeerTube", "Bandcamp", "media.ccc.de")],
            )

    def test_the_lookup_string_of_the_shared_module_counts(self):
        with tempfile.TemporaryDirectory() as tmp:
            apk = Path(tmp) / "full.apk"
            self.make_archive(apk, {"classes.dex": b"app.player.resolver.pages.PageMediaResolver"})
            self.assertIn("classes.dex: app.player.resolver.pages", android_release.resolver_hits(apk))

    def test_the_exo_only_apk_must_hold_the_resolver_and_the_extractor(self):
        with tempfile.TemporaryDirectory() as tmp:
            both, half = Path(tmp) / "exo.apk", Path(tmp) / "half.apk"
            self.make_archive(both, {
                "classes.dex": b"Lapp/player/resolver/pages/PageMediaResolver;",
                "classes3.dex": b"Lorg/schabi/newpipe/extractor/StreamInfo;",
            })
            self.make_archive(half, {
                "classes.dex": b"Lapp/player/resolver/pages/PageMediaResolver;",
                # Outside a dex, the extractor does not count.
                "assets/Lorg/schabi/newpipe/extractor/.txt": b"Lorg/schabi/newpipe/extractor/",
            })
            with mock.patch("builtins.print"):
                android_release.check_has_resolver(both)
            with self.assertRaises(SystemExit) as raised:
                android_release.check_has_resolver(half)
            self.assertIn("half.apk", str(raised.exception))
            self.assertIn("Lorg/schabi/newpipe/extractor/", str(raised.exception))

    def test_the_exo_only_build_links_the_resolver_module_once(self):
        module = android_release.APP_MODULE.read_text(encoding="utf-8")
        self.assertNotIn("//resolver", module)
        linked = android_release.with_resolver(module)
        self.assertEqual(linked.count("  - //shared\n  - //resolver\n"), 1)
        self.assertEqual(linked.replace("  - //resolver\n", "", 1), module)

    def test_a_module_file_without_one_shared_line_or_with_the_resolver_stops_the_build(self):
        for module in ("dependencies:\n  - //other\n", "  - //shared\n  - //shared\n", "  - //shared\n  - //resolver\n"):
            with self.assertRaises(SystemExit):
                android_release.with_resolver(module)

    def test_only_the_resolver_rules_name_the_resolver(self):
        store = android_release.R8_RULES.read_text(encoding="utf-8")
        resolver = android_release.RESOLVER_R8_RULES.read_text(encoding="utf-8")
        for word in ("newpipe", "schabi", "mozilla", "resolver.pages"):
            self.assertNotIn(word, store)
        self.assertIn("-keep class app.player.resolver.pages.** { *; }", resolver)
        self.assertIn("-keep class org.schabi.newpipe.extractor.** { *; }", resolver)


class PlayReviewCheckTest(unittest.TestCase):
    """Only the full app may hold the closed review library of Google Play."""

    def make_apk(self, path: Path, dex: bytes) -> Path:
        with zipfile.ZipFile(path, "w") as zf:
            zf.writestr("classes.dex", dex)
        return path

    def test_the_exo_only_build_leaves_the_module_out(self):
        module = android_release.APP_MODULE.read_text(encoding="utf-8")
        self.assertIn("  - //shared\n", module)
        self.assertNotIn("- //play-review", android_release.without_play_review(module))
        with self.assertRaises(SystemExit):
            android_release.without_play_review("dependencies:\n  - //shared\n")

    def test_the_exo_only_apk_must_hold_no_google_play_class(self):
        with tempfile.TemporaryDirectory() as tmp, mock.patch("builtins.print"):
            # The shared module names the class for its lookup, with dots. That is not the class.
            android_release.check_no_play_library(self.make_apk(Path(tmp) / "exo.apk", b"app.review.play.PlayReview"))
            for name in (b"Lapp/review/play/PlayReview;", b"Lcom/google/android/play/core/review/a;", b"Lcom/google/android/gms/tasks/Task;"):
                with self.assertRaises(SystemExit):
                    android_release.check_no_play_library(self.make_apk(Path(tmp) / "bad.apk", name))

    def test_the_full_apk_must_hold_the_review_sheet(self):
        with tempfile.TemporaryDirectory() as tmp, mock.patch("builtins.print"):
            android_release.check_has_play_review(self.make_apk(Path(tmp) / "full.apk", b"Lapp/review/play/PlayReview;"))
            with self.assertRaises(SystemExit):
                android_release.check_has_play_review(self.make_apk(Path(tmp) / "none.apk", b"app.review.play.PlayReview"))

    def test_the_full_app_may_hold_only_the_packages_of_the_review_library(self):
        review, ads, tink = "com.google.android.play.core.review.zza", "com.google.android.gms.ads.AdView", "com.google.crypto.tink.Aead"
        names = {"a": review, "b": ads, "c": tink, "d": "app.Main"}
        self.assertEqual(apk_api_check.forbidden_classes(names), sorted([review, ads, tink]))
        self.assertEqual(apk_api_check.forbidden_classes(names, apk_api_check.PLAY_REVIEW_PACKAGES), sorted([ads, tink]))


class ResolverLicencesFileTest(unittest.TestCase):
    def test_the_kotlin_file_gives_back_its_json(self):
        document = '{"libraries":[{"name":"a \\"b\\" $c \\\\ d","x":"' + "y" * 300 + '"}],"licenses":{}}'
        source = licences.kotlin_source(document)
        self.assertTrue(all(len(line) <= licences.KOTLIN_LINE + len('    "",') for line in source.splitlines() if line.startswith('    "')))
        with tempfile.TemporaryDirectory() as tmp:
            target = Path(tmp) / "ResolverLicences.kt"
            target.write_text(source, encoding="utf-8")
            with mock.patch.object(licences, "RESOLVER_OUTPUT", target):
                self.assertEqual(licences.previous_resolver_document(), json.loads(document))

    def test_the_committed_kotlin_file_holds_valid_json(self):
        document = licences.previous_resolver_document()
        names = [entry["uniqueId"] for entry in document["libraries"]]
        self.assertIn("com.github.TeamNewPipe:NewPipeExtractor", names)
        self.assertTrue(all(set(entry["targets"]) <= {"android", "desktop"} for entry in document["libraries"]))


class AltStoreFeedTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.ipa = Path(self.tmp.name) / "synkplay-0.29.0-ios.ipa"
        info = {"CFBundleShortVersionString": "0.29.0", "CFBundleVersion": "42", "MinimumOSVersion": "15.0"}
        with zipfile.ZipFile(self.ipa, "w") as archive:
            archive.writestr("Payload/app.app/Info.plist", plistlib.dumps(info, fmt=plistlib.FMT_BINARY))
            archive.writestr("Payload/app.app/Frameworks/x.framework/Info.plist", plistlib.dumps({}))

    def tearDown(self):
        self.tmp.cleanup()

    def entry(self):
        return altstore_feed.feed_entry(self.ipa, "https://example.com/a.ipa", "2027-01-01T00:00:00+00:00", "Notes")

    def test_the_entry_describes_the_ipa(self):
        entry = self.entry()
        self.assertEqual((entry["version"], entry["buildVersion"], entry["minOSVersion"]), ("0.29.0", "42", "15.0"))
        self.assertEqual(entry["size"], self.ipa.stat().st_size)

    def test_a_second_run_replaces_the_entry(self):
        old = {"version": "0.29.0", "buildVersion": "41", "size": 1}
        feed = {"apps": [{"versions": [old, {"version": "0.28.0"}]}]}
        versions = altstore_feed.with_entry(feed, self.entry())["apps"][0]["versions"]
        self.assertEqual([v["version"] for v in versions], ["0.29.0", "0.28.0"])
        self.assertEqual(versions[0]["buildVersion"], "42")

    def test_an_older_release_does_not_become_the_offered_one(self):
        feed = {"apps": [{"versions": [{"version": "0.30.0"}, {"version": "0.9.0"}]}]}
        versions = altstore_feed.with_entry(feed, self.entry())["apps"][0]["versions"]
        self.assertEqual([v["version"] for v in versions], ["0.30.0", "0.29.0", "0.9.0"])


class DeployWebTest(unittest.TestCase):
    def test_only_a_plain_domain_name_passes(self):
        self.assertEqual(deploy_web.domain_name("Watch.Example.org"), "watch.example.org")
        for text in ("localhost", "a;b.org", "https://example.org", "-a.org", "a b.org", "example.org/x", "example.org\n"):
            with self.assertRaises(argparse.ArgumentTypeError, msg=text):
                deploy_web.domain_name(text)

    def test_the_setup_names_the_domain_everywhere(self):
        setup = deploy_web.setup_file("watch.example.org")
        self.assertTrue(setup.startswith("#!/bin/bash\n"))
        self.assertIn("\nwatch.example.org {", setup)
        self.assertIn("--origin https://watch.example.org --trust-proxy", setup)
        self.assertNotIn("DOMAIN", setup)

    def test_the_page_of_the_repository_takes_the_bridge_address(self):
        html = (deploy_web.ROOT / "webApp" / "resources" / "index.html").read_text()
        self.assertIn('content="wss://watch.example.org/bridge"', deploy_web.page_with_bridge(html, "watch.example.org"))

    def test_a_page_without_the_empty_bridge_line_stops_the_deploy(self):
        with self.assertRaises(SystemExit):
            deploy_web.page_with_bridge("<html></html>", "watch.example.org")

    def test_the_player_files_have_the_version_of_the_library(self):
        catalog = (deploy_web.ROOT / "libs.versions.toml").read_text()
        self.assertIn(f'\nkiteplayer = "{deploy_web.KITEPLAYER}"\n', catalog)

    def test_only_modules_and_licences_leave_a_player_archive(self):
        archive = io.BytesIO()
        with zipfile.ZipFile(archive, "w") as files:
            for name in ("kite.mjs", "kite.wasm", "kiteass.mjs", "licenses/COPYING", "licenses/kiteplayer/NOTICE",
                         "../kite.mjs", "licenses/../../x", "build-info/web.txt", "page.html"):
                files.writestr(name, name)
        self.assertEqual(set(deploy_web.player_parts(archive.getvalue())),
                         {"kite.mjs", "kite.wasm", "kiteass-module.mjs", "licenses/COPYING", "licenses/kiteplayer/NOTICE"})

    def test_only_the_name_section_leaves_the_app_file(self):
        def section(kind: int, content: bytes) -> bytes:
            return bytes([kind, len(content) & 127 | 128, len(content) >> 7]) + content

        header = b"\0asm\1\0\0\0"
        code = section(10, b"\0\4name" + b"x" * 300)
        other = section(0, b"\5other" + b"y" * 200)
        names = section(0, b"\4name" + b"z" * 5000)
        self.assertEqual(deploy_web.without_names(header + code + names + other), header + code + other)

    def test_the_page_learns_the_size_of_each_app_file(self):
        html = (deploy_web.ROOT / "webApp" / "resources" / "index.html").read_text()
        with tempfile.TemporaryDirectory() as folder:
            (Path(folder) / "webApp.wasm").write_bytes(b"x" * 42)
            self.assertIn("content='{\"webApp.wasm\": 42}'", deploy_web.page_with_sizes(html, Path(folder)))


if __name__ == "__main__":
    unittest.main()
