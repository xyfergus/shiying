"""Build and verify the signed Android APK, optionally publish to GitHub."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess

ROOT = Path(__file__).resolve().parents[1]
REPO = "xyfergus/shiying"


def read(*cmd):
    return subprocess.check_output(cmd, text=True, encoding="utf-8").strip()


def run(*cmd):
    subprocess.run(cmd, check=True)


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def prepare(version, apk, folder):
    android = folder / f"Shiying-{version}.apk"
    shutil.copyfile(apk, android)
    sums = folder / f"SHA256SUMS-{version}.txt"
    sums.write_text(f"{hashlib.sha256(android.read_bytes()).hexdigest()}  {android.name}\n",
                    encoding="ascii")
    base = f"https://github.com/{REPO}/releases/download/v{version}"
    notes = folder / "release.md"
    notes.write_text(f"""| 平台 | 下载 |
| --- | --- |
| Android 10+ | [下载 APK]({base}/{android.name}) |
""", encoding="utf-8")
    return [android, sums], notes


def main():
    os.chdir(ROOT)
    parser = argparse.ArgumentParser()
    parser.add_argument("--publish", action="store_true", help="Publish after Android checks pass")
    args = parser.parse_args()
    version = re.search(r"versionName\s*=\s*'(\d+\.\d+\.\d+)'",
                        Path("app/build.gradle").read_text(encoding="utf-8"))[1]
    tag = "v" + version
    if args.publish:
        head = read("git", "rev-parse", "HEAD")
        require(not read("git", "status", "--porcelain"), "Commit changes first")
        require(head == read("gh", "api", f"repos/{REPO}/commits/main", "--jq", ".sha"),
                "Push the release commit to main first")
        require(not read("git", "ls-remote", "--tags",
                         "origin", "refs/tags/" + tag), "Tag already exists")
    run(str(ROOT / "gradlew.bat") if os.name == "nt" else "./gradlew",
        "testDebugUnitTest", "lintRelease", "assembleRelease")
    apk = Path("app/build/outputs/apk/release/app-release.apk")
    tools = Path(os.environ["ANDROID_HOME"]) / "build-tools" / "36.0.0"
    signer = tools / ("apksigner.bat" if os.name == "nt" else "apksigner")
    aapt = tools / ("aapt.exe" if os.name == "nt" else "aapt")
    require(f"versionName='{version}'" in read(str(aapt), "dump", "badging", str(apk)),
            "Android version mismatch")
    cert = read(str(signer), "verify", "--print-certs", str(apk))
    require("3d80dead6300ffeb571292fd748754615f5d39d045edc02799d8fbe7b5672045" in cert,
            "Unexpected Android signing certificate")
    folder = Path("dist") / tag
    folder.mkdir(parents=True, exist_ok=True)
    files, notes = prepare(version, apk, folder)
    print(notes.read_text(encoding="utf-8"))
    if not args.publish:
        return
    require(read("git", "rev-parse", "HEAD") == head and not read("git", "status", "--porcelain"),
            "Workspace changed during build")
    run("gh", "release", "create", tag, *files, "--repo", REPO, "--target", head,
        "--title", f"拾影 {version}", "--notes-file", notes, "--draft")
    assets = json.loads(read("gh", "release", "view", tag, "--repo", REPO, "--json", "assets"))["assets"]
    remote = {item["name"]: item["digest"] for item in assets}
    for path in files:
        require(remote.get(path.name) == "sha256:" + hashlib.sha256(path.read_bytes()).hexdigest(),
                "Asset verification failed. Release remains a draft.")
    run("gh", "release", "edit", tag, "--repo", REPO, "--draft=false", "--latest")


if __name__ == "__main__":
    main()
