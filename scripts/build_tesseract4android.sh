#!/usr/bin/env bash
# Builds the OCR library the app links (apps/pdfcraft-android/android/app/libs/tesseract4android-4.9.0.aar)
# from source: Tesseract4Android 4.9.0 (Apache-2.0; it carries Tesseract, Leptonica, libjpeg and libpng
# sources), "standard" flavour (no OpenMP), release, only the ABIs the app ships, with the app's NDK.
#
# F-Droid's build deletes the prebuilt AAR and runs this on its srclib checkout (docs/fdroid/). Anyone
# can run it to check the library from source:
#
#   git clone --branch 4.9.0 https://github.com/adaptech-cz/Tesseract4Android /tmp/t4a
#   scripts/build_tesseract4android.sh /tmp/t4a apps/pdfcraft-android/android/app/libs/tesseract4android-4.9.0.aar
#
# Arguments: <Tesseract4Android checkout> <output .aar> [ABIs, comma separated; default arm64-v8a,armeabi-v7a]
# GRADLE overrides the Gradle command (default: the checkout's ./gradlew; F-Droid passes `gradle`).
set -euo pipefail

src=${1:?usage: build_tesseract4android.sh <Tesseract4Android checkout> <output .aar> [abis]}
out=${2:?output .aar path}
abis=${3:-arm64-v8a,armeabi-v7a}  # both APKs of a release link this AAR (#1090)
ndk=29.0.14206865   # app/build.gradle.kts ndkVersion
out=$(realpath -m "$out")

cd "$src"
test -f tesseract4android/build.gradle || { echo "$src is not a Tesseract4Android checkout" >&2; exit 1; }

# The app's NDK, and only the app's ABIs ('arm64-v8a','armeabi-v7a').
quoted=$(printf "'%s'," ${abis//,/ }); quoted=${quoted%,}
sed -i -e "s/ndkVersion \"[^\"]*\"/ndkVersion \"$ndk\"/" \
    -e "s#//abiFilters .*#abiFilters $quoted#" tesseract4android/build.gradle
grep -q "abiFilters $quoted" tesseract4android/build.gradle || { echo "could not set abiFilters" >&2; exit 1; }
# Reproducible (F-Droid compares its build with the GitHub APK): no build folder or NDK folder may
# reach the libraries (Tesseract's asserts keep __FILE__, and the debug info feeds the build ID), so
# both are mapped to fixed names.
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$(sed -n 's/^sdk.dir=//p' local.properties 2>/dev/null)}}
ndkdir=${ANDROID_NDK_HOME:-$sdk/ndk/$ndk}
case "$ndkdir" in */$ndk|*/$ndk/) ;; *) ndkdir=$sdk/ndk/$ndk ;; esac
test -d "$ndkdir" || { echo "NDK $ndk not found at $ndkdir (set ANDROID_HOME or ANDROID_NDK_HOME)" >&2; exit 1; }
maps="-ffile-prefix-map=$(pwd -P)=/t4a -ffile-prefix-map=$(cd "$ndkdir" && pwd -P)=/ndk"
sed -i -e "s#arguments \"-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON\"#&\n\t\t\t\tcFlags \"$maps\"\n\t\t\t\tcppFlags \"$maps\"#" \
    tesseract4android/build.gradle
grep -q "cppFlags \"-ffile-prefix-map" tesseract4android/build.gradle || { echo "could not set the path maps" >&2; exit 1; }
# No JitPack repository and no sample app: only the library is built, from Maven Central and Google.
sed -i -e "/jitpack.io/d" build.gradle

JITPACK=1 ${GRADLE:-./gradlew} --no-daemon :tesseract4android:assembleStandardRelease

mkdir -p "$(dirname "$out")"
cp tesseract4android/build/outputs/aar/tesseract4android-standard-release.aar "$out"
echo "built $out"
