#!/bin/bash
#
# F-Droid prebuild step.
#
# The fdroiddata recipe invokes this as
#     ../prebuild_fdroid.sh <additional-build-number> <app-id> <app-hash>
# with the app module (the recipe's `subdir:`) as the working directory.
#
# Everything the recipe used to spell out as a list of `sed` commands lives here instead: a new
# build entry then stays short, and the patching travels in the same commit as the sources it
# patches, so a change to the jni build scripts can never drift away from the sed that fixes them.

set -eu

if [ ! -d ../TMessagesProj/jni ]; then
    echo "prebuild_fdroid.sh: run me from the app module directory (the recipe's subdir:)" >&2
    exit 1
fi

vars=../gradle.properties

# Java 21, and drop what cannot ship on F-Droid (Play Services, GMS captcha).
sed -i -e '/JavaVersion/s/17/21/' {../TMessagesProj,.}/build.gradle
sed -i -e '/com\.google\.android\.play/d' -e '/play-services/d' ../TMessagesProj/build.gradle
sed -i -e '/gms/d' ../TMessagesProj/src/main/java/org/telegram/messenger/CaptchaController.java
# Media3 1.11 moved its included build to Kotlin DSL and version-catalog aliases.
media=../TMessagesProj_Modules/media/libraries
if [ -f "$media/cast/build.gradle.kts" ]; then
    sed -i -e '/api(libs\.gms\.play\.services\.cast\.framework)/d' "$media/cast/build.gradle.kts"
    sed -i -e '/runtimeOnly(libs\.play\.services\.cronet)/d' "$media/datasource_cronet/build.gradle.kts"
    sed -i -e '/api("com\.google\.ads\.interactivemedia\.v3:/,/^  }$/d' "$media/exoplayer_ima/build.gradle.kts"
else
    sed -i -e '/play-services-cast-framework/d' "$media/cast/build.gradle"
    sed -i -e '/play-services-cronet/d' "$media/datasource_cronet/build.gradle"
    sed -i -e '/ads.interactivemedia.v3/,+2d' "$media/exoplayer_ima/build.gradle"
fi

# Build flags the recipe passes in.
echo "DUMMY_CONST=0" >> $vars
echo "ADDITIONAL_BUILD_NUMBER=$1" >> $vars
echo "APP_ID=$2" >> $vars
echo "APP_HASH=$3" >> $vars
echo "F_DROID=1" >> $vars
echo "org.gradle.workers.max=1" >> $vars

# The native Rust bundle selects its toolchain in rust-toolchain.toml.
# Fetch its dependencies during prebuild, before the offline build phase.
bundle=../TMessagesProj/jni/rust-bundle
rust_toolchain=$(sed -n 's/^channel = "\([0-9.]*\)"$/\1/p' "$bundle/rust-toolchain.toml")
[ -n "$rust_toolchain" ] || { echo "Missing pinned Rust bundle toolchain" >&2; exit 1; }
rustup toolchain install "$rust_toolchain" --profile minimal
rustup target add --toolchain "$rust_toolchain" \
    aarch64-linux-android armv7-linux-androideabi i686-linux-android x86_64-linux-android
(cd "$bundle" && cargo "+$rust_toolchain" fetch --locked \
    --target aarch64-linux-android --target armv7-linux-androideabi)
