#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p .build
xcrun swiftc App/{Downloader,VideoSource}.swift Tests/Checks.swift -o .build/checks
.build/checks
