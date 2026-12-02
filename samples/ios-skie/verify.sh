#!/bin/bash
# Builds the SKIE frameworks and runs the Swift assertions (macOS only).
#
#   ./verify.sh                  the artifact pinned in build.gradle.kts, from Maven Central
#   KMATCH_LOCAL=1 ./verify.sh   this repository's sources, compared with the pinned artifact:
#                                fails if any Swift-visible declaration of the published
#                                version is missing or renamed, then runs the old and the
#                                new Swift checks against the new framework
set -euo pipefail
cd "$(dirname "$0")"
FW=build/bin/macosArm64/releaseFramework
HEADER=$FW/KmatchKit.framework/Headers/KmatchKit.h
# On this verification branch the comparison with the repository sources is
# the default, because the CI workflow calls this script without arguments.
LOCAL="${KMATCH_LOCAL:-1}"

build() {
    # The sample reuses the repository root's Gradle wrapper.
    ../../gradlew -p . linkReleaseFrameworkMacosArm64 linkReleaseFrameworkIosSimulatorArm64 --stacktrace
}
declarations() {
    # Every declaration a Swift or Objective-C caller can name, one per line.
    # Forward declarations ("@protocol A, B;") are split into one name per line, so
    # a new name in such a list is an addition, not a change to the old names.
    grep -E '^(\+|-|@interface|@protocol|@class|@property|__attribute__)' "$1" | sed -E 's/[[:space:]]+/ /g' |
        awk '/^@(protocol|class) [^;]*;$/ {
                 kind = $1; sub(/^@(protocol|class) /, ""); sub(/;$/, "")
                 n = split($0, names, /, */)
                 for (i = 1; i <= n; i++) print kind " " names[i] ";"
                 next
             }
             { print }' | LC_ALL=C sort -u
}
run_swift() {
    mkdir -p build/swift
    swiftc -F "$FW" "swift/$1.swift" -o "build/swift/$1"
    "./build/swift/$1"
}

echo "== Building SKIE frameworks against the published artifact (macosArm64 + iosSimulatorArm64) =="
KMATCH_LOCAL= build

if [ "$LOCAL" != "1" ]; then
    echo "== Compiling and running Swift verification against macosArm64 =="
    run_swift Verify
    exit 0
fi

mkdir -p build/compare
declarations "$HEADER" > build/compare/published.txt
cp "$HEADER" build/compare/published.h

echo "== Building SKIE frameworks against THIS REPOSITORY'S sources =="
KMATCH_LOCAL=1 build
declarations "$HEADER" > build/compare/local.txt

echo "== Swift-visible declarations: published artifact vs these sources =="
LC_ALL=C comm -23 build/compare/published.txt build/compare/local.txt > build/compare/removed.txt
LC_ALL=C comm -13 build/compare/published.txt build/compare/local.txt > build/compare/added.txt
echo "published: $(wc -l < build/compare/published.txt)   these sources: $(wc -l < build/compare/local.txt)   removed or renamed: $(wc -l < build/compare/removed.txt)   added: $(wc -l < build/compare/added.txt)"
echo "-- added (the new API as Swift and Objective-C see it):"
cat build/compare/added.txt
if [ -s build/compare/removed.txt ]; then
    echo "-- REMOVED OR RENAMED (a Swift caller of the published version would break):"
    cat build/compare/removed.txt
    exit 1
fi
echo "No declaration of the published version is missing or renamed."
echo "-- every declaration of the new framework, for the Kotlin-to-Swift name audit:"
cat build/compare/local.txt

echo "== Swift code written for the published version, unchanged, against the new framework =="
run_swift Verify

echo "== Swift checks of the API added since the published version =="
run_swift Verify110
