"""Tests for the release scripts. Run: python3 -B -m unittest discover -s scripts -p 'test_*.py'

They build their own SDK folders and APKs in a temporary folder and need no Android SDK.
"""
import os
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
import android_release  # noqa: E402
import apk_api_check  # noqa: E402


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

    def test_a_per_abi_apk_holds_one_abi_is_aligned_and_reproducible(self):
        abis = ["arm64-v8a", "armeabi-v7a", "x86_64"]
        with tempfile.TemporaryDirectory() as tmp:
            source = Path(tmp) / "in.apk"
            self.make_apk(source, abis)
            originals = {f"lib/{abi}/libapp.so": abi.encode() * 300 for abi in abis}
            with mock.patch.object(android_release, "merged_libraries", return_value=originals), \
                    mock.patch.object(android_release, "revision_record", return_value=None):
                first, second = Path(tmp) / "a.apk", Path(tmp) / "b.apk"
                android_release.strip_libraries(source, first, "arm64-v8a")
                android_release.strip_libraries(source, second, "arm64-v8a")
            self.assertEqual(first.read_bytes(), second.read_bytes())
            with zipfile.ZipFile(first) as zf, zipfile.ZipFile(source) as original:
                self.assertEqual(sorted(n for n in zf.namelist() if n.startswith("lib/")), ["lib/arm64-v8a/libapp.so"])
                library = zf.getinfo("lib/arm64-v8a/libapp.so")
                raw = first.read_bytes()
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


if __name__ == "__main__":
    unittest.main()
