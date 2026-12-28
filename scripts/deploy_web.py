#!/usr/bin/env python3
"""Puts the web app and its bridge on a server of your own.

Usage:
  python3 scripts/deploy_web.py setup <domain> --ssh <user@host>   set up an Ubuntu 24.04 server
  python3 scripts/deploy_web.py setup <domain>    print the setup script, change nothing
  python3 scripts/deploy_web.py deploy <domain>   build, upload, start and check
  python3 scripts/deploy_web.py stage <domain>    build and prepare the files, upload nothing

"setup" installs Caddy, Java and the service of the bridge. The user needs root rights or sudo. If
the provider has a "User data" field for new servers, you can paste the printed script there instead.

"deploy" connects over SSH as root@<domain>. Pass --ssh <user@host> for another address. It needs no
root rights, but it must be the user who ran the setup. Pass --skip-build to upload the files of the
last build. A deploy restarts the bridge, so open rooms reconnect once.
"""

import argparse
import gzip
import re
import shutil
import subprocess
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SETUP = ROOT / "webBridge" / "deploy" / "setup-server.sh"
PAGE = ROOT / "build" / "tasks" / "_webApp_buildWasmJsAppWasmJsRelease"
JAR = ROOT / "build" / "tasks" / "_webBridge_executableJarJvm" / "webBridge-jvm-executable.jar"
STAGE = ROOT / "build" / "web-deploy"

EMPTY_BRIDGE = '<meta name="synkplay-bridge" content="">'
# Caddy sends these ready-made files, so it does not compress 38 MB again for each visitor.
COMPRESSED = {".wasm", ".mjs", ".js", ".ttf", ".otf", ".json", ".svg"}
DOMAIN = re.compile(r"(?=.{1,253}$)[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+")


def domain_name(text: str) -> str:
    """The domain goes into a config file and a shell command, so nothing else may pass."""
    if not DOMAIN.fullmatch(text.lower()):
        raise argparse.ArgumentTypeError(f"{text!r} is not a domain name such as watch.example.org")
    return text.lower()


def setup_file(domain: str) -> str:
    return SETUP.read_text().replace("DOMAIN", domain)


def page_with_bridge(html: str, domain: str) -> str:
    if html.count(EMPTY_BRIDGE) != 1:
        raise SystemExit(f"index.html must contain this line once: {EMPTY_BRIDGE}")
    return html.replace(EMPTY_BRIDGE, f'<meta name="synkplay-bridge" content="wss://{domain}/bridge">')


def run(*command: str, text: str | None = None) -> None:
    print("$", " ".join(command), flush=True)
    if subprocess.run(command, cwd=ROOT, input=text, text=True).returncode != 0:
        raise SystemExit(f"This command failed: {' '.join(command)}")


def build() -> None:
    run("./kotlin", "build", "-m", "webApp", "-p", "wasmJs", "-v", "release")
    run("./kotlin", "package", "-m", "webBridge", "-f", "executable-jar")


def stage(domain: str) -> None:
    for needed in (PAGE / "index.html", JAR):
        if not needed.is_file():
            raise SystemExit(f"{needed.relative_to(ROOT)} is missing. Run again without --skip-build.")
    shutil.rmtree(STAGE, ignore_errors=True)
    shutil.copytree(PAGE, STAGE / "page")
    shutil.copy2(JAR, STAGE / "webBridge.jar")
    index = STAGE / "page" / "index.html"
    index.write_text(page_with_bridge(index.read_text(), domain))
    for file in list((STAGE / "page").rglob("*")):
        if file.suffix in COMPRESSED:
            file.with_name(file.name + ".gz").write_bytes(gzip.compress(file.read_bytes(), mtime=0))
    print(f"The files are in {STAGE.relative_to(ROOT)}.")


def set_up(ssh: str, domain: str) -> None:
    """The script goes over first, so the terminal stays free for the password of sudo."""
    run("ssh", ssh, "cat > synkplay-setup.sh", text=setup_file(domain))
    run("ssh", "-t", ssh, 'if [ "$(id -u)" = 0 ]; then bash synkplay-setup.sh; else sudo bash synkplay-setup.sh; fi')
    run("ssh", ssh, "rm synkplay-setup.sh")


def upload(ssh: str) -> None:
    run("ssh", ssh, "cloud-init status --wait >/dev/null 2>&1; test -f /etc/systemd/system/synkplay-bridge.service"
        " || { echo 'Run the setup command first.' >&2; exit 1; }")
    run("rsync", "-rtz", "--delete", f"{STAGE}/page/", f"{ssh}:/srv/synkplay/")
    run("rsync", "-tz", f"{STAGE}/webBridge.jar", f"{ssh}:/opt/synkplay/webBridge.jar")
    restart = "systemctl restart synkplay-bridge"
    run("ssh", ssh, f'if [ "$(id -u)" = 0 ]; then {restart}; else sudo -n /usr/bin/{restart}; fi')


def check(domain: str) -> None:
    """The first start also waits for the certificate, so each address gets a minute."""
    for url in (f"https://{domain}/bridge/health", f"https://{domain}/"):
        last = ""
        for _ in range(20):
            try:
                with urllib.request.urlopen(url, timeout=10) as answer:
                    print(f"{url} answers {answer.status}.")
                    break
            except (urllib.error.URLError, OSError) as e:
                last = str(e)
                time.sleep(3)
        else:
            raise SystemExit(f"{url} does not answer: {last}")


def main() -> None:
    parser = argparse.ArgumentParser(description="Puts the web app and its bridge on a server.")
    parser.add_argument("command", choices=["setup", "stage", "deploy"])
    parser.add_argument("domain", type=domain_name)
    parser.add_argument("--ssh", help="the SSH address (deploy uses root@<domain> without it)")
    parser.add_argument("--skip-build", action="store_true", help="use the files of the last build")
    args = parser.parse_args()
    if args.command == "setup":
        if args.ssh:
            set_up(args.ssh, args.domain)
        else:
            sys.stdout.write(setup_file(args.domain))
        return
    if not args.skip_build:
        build()
    stage(args.domain)
    if args.command == "deploy":
        upload(args.ssh or f"root@{args.domain}")
        check(args.domain)


if __name__ == "__main__":
    main()
