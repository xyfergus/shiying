#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p .build
xcrun swiftc App/{Downloader,VideoSource}.swift Tests/Checks.swift -o .build/checks
.build/checks
xcrun swift Tests/Fixture.swift "$PWD/.build/fixture.mp4"
device=$(xcrun simctl list devices available -j | python3 -c 'import json,sys; print(next(d["udid"] for platform, devices in json.load(sys.stdin)["devices"].items() if "iOS" in platform for d in devices if "iPhone" in d["name"]))')
xcrun simctl boot "$device" || xcrun simctl bootstatus "$device" -b
xcodebuild -project Shiying.xcodeproj -scheme Shiying -derivedDataPath .build/Xcode CODE_SIGNING_ALLOWED=NO -configuration Release -destination 'generic/platform=iOS' build -quiet
xcodebuild -project Shiying.xcodeproj -scheme Shiying -derivedDataPath .build/Xcode CODE_SIGNING_ALLOWED=NO -configuration Debug -destination "platform=iOS Simulator,id=$device" build -quiet
products=.build/Xcode/Build/Products
ditto -c -k --keepParent "$products/Release-iphoneos/Shiying.app" .build/Shiying-iphoneos-unsigned.zip
ditto -c -k --keepParent "$products/Debug-iphonesimulator/Shiying.app" .build/Shiying-simulator.zip
xcrun simctl bootstatus "$device" -b
app=app.shiying.video
xcrun simctl install "$device" "$products/Debug-iphonesimulator/Shiying.app"
xcrun simctl privacy "$device" grant photos-add "$app"
docs="$(xcrun simctl get_app_container "$device" "$app" data)/Documents"
mkdir -p "$docs"
cp .build/fixture.mp4 "$docs/fixture.mp4"
xcrun simctl launch "$device" "$app" --test-save
for i in {1..60}; do
  if [[ -e "$docs/failed" ]]; then cat "$docs/failed"; exit 1; fi
  if [[ -e "$docs/passed" ]]; then
    xcrun simctl io "$device" screenshot .build/simulator.png
    echo 'PhotoKit save and history passed'
    exit 0
  fi
  sleep 1
done
echo 'Simulator save timed out'
exit 1
