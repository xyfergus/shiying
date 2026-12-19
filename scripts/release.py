"""Build on Windows + GitHub macOS, then publish both files as one release."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import plistlib
import re
import shutil
import subprocess
from tempfile import TemporaryDirectory
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

ROOT = Path(__file__).resolve().parents[1]
REPO = "xyfergus/shiying"


def read(*cmd):
    return subprocess.check_output(cmd, text=True, encoding="utf-8").strip()


def run(*cmd):
    subprocess.run(cmd, check=True)


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def package(source, destination, version):
    root = "Shiying.app/"
    with ZipFile(source) as archive:
        info = plistlib.loads(archive.read(root + "Info.plist"))
        require(info["CFBundleIdentifier"] == "app.shiying.video" and
                info["CFBundleSupportedPlatforms"] == ["iPhoneOS"] and
                info["CFBundleShortVersionString"] == version, "Wrong iOS build")
        binary = root + info["CFBundleExecutable"]
        require(archive.getinfo(binary).file_size > 0, "Missing iPhone executable")
        with ZipFile(destination, "w") as ipa:
            for item in archive.infolist():
                name = item.filename
                if name.startswith("__MACOSX/"):
                    continue
                require(name.startswith(root) and ".." not in name.split("/") and "\\" not in name,
                        "Unexpected bundle path")
                entry = ZipInfo("Payload/" + name, item.date_time)
                entry.create_system = 3
                entry.external_attr = (0o40755 if item.is_dir() else
                                       0o100755 if name == binary else 0o100644) << 16
                ipa.writestr(entry, archive.read(item), compress_type=ZIP_DEFLATED)
    with ZipFile(destination) as ipa:
        require(ipa.testzip() is None, "Invalid IPA")


def prepare(version, apk, bundle, folder):
    android = folder / f"Shiying-{version}.apk"
    ios = folder / f"Shiying-{version}-unsigned.ipa"
    shutil.copyfile(apk, android)
    package(bundle, ios, version)
    sums = folder / f"SHA256SUMS-{version}.txt"
    sums.write_text("".join(f"{hashlib.sha256(p.read_bytes()).hexdigest()}  {p.name}\n"
                            for p in (android, ios)), encoding="ascii")
    base = f"https://github.com/{REPO}/releases/download/v{version}"
    notes = folder / "release.md"
    notes.write_text(f"""| 平台 | 下载 |
| --- | --- |
| Android 10+ | [下载 APK]({base}/{android.name}) |
| iOS 16+ | [下载 IPA]({base}/{ios.name})（需自行签名） |
""", encoding="utf-8")
    return [android, ios, sums], notes


def main():
    os.chdir(ROOT)
    parser = argparse.ArgumentParser()
    parser.add_argument("--publish", action="store_true", help="Publish after both builds pass")
    args = parser.parse_args()
    version = re.search(r"versionName\s*=\s*'(\d+\.\d+\.\d+)'",
                        Path("app/build.gradle").read_text(encoding="utf-8"))[1]
    tag = "v" + version
    head = read("git", "rev-parse", "HEAD")
    require(not read("git", "status", "--porcelain"), "Commit changes first")
    require(head == read("gh", "api", f"repos/{REPO}/commits/main", "--jq", ".sha"),
            "Push the release commit to main first")
    if args.publish:
        require(not read("git", "ls-remote", "--tags",
                         "origin", "refs/tags/" + tag), "Tag already exists")
    url = read("gh", "workflow", "run", "ios.yml", "--repo", REPO, "--ref", "main")
    match = re.search(r"/actions/runs/(\d+)", url)
    require(match, "Cannot identify iOS run. Update GitHub CLI.")
    job = match[1]
    print(url, flush=True)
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
    run("gh", "run", "watch", job, "--repo", REPO, "--exit-status", "--interval", "15")
    require(read("gh", "run", "view", job, "--repo", REPO, "--json", "headSha",
                 "--jq", ".headSha") == head, "Different iOS commit")
    folder = Path("dist") / tag
    folder.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory() as tmp:
        run("gh", "run", "download", job, "--repo", REPO, "-n", "Shiying-iOS", "-D", tmp)
        bundle, = Path(tmp).rglob("Shiying-iphoneos-unsigned.zip")
        files, notes = prepare(version, apk, bundle, folder)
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
