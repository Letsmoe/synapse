#!/bin/sh
# Builds libsynapse_generator.a for one iOS SDK. Needs macOS with Xcode and CMake.
#
# Usage: buildGeneratorIos.sh <iphoneos|iphonesimulator> <outputDirectory>
set -eu

sdkName="$1"
outputDirectory="$2"
scriptDirectory="$(cd "$(dirname "$0")" && pwd)"
generatorDirectory="$scriptDirectory/../../generator"

cmake -S "$generatorDirectory" -B "$outputDirectory" \
    -DCMAKE_SYSTEM_NAME=iOS \
    -DCMAKE_OSX_SYSROOT="$sdkName" \
    -DCMAKE_OSX_ARCHITECTURES=arm64 \
    -DCMAKE_OSX_DEPLOYMENT_TARGET=16.0 \
    -DCMAKE_BUILD_TYPE=Release \
    -DSYNAPSE_GENERATOR_BUILD_TESTS=OFF

cmake --build "$outputDirectory" --target synapse_generator --parallel
