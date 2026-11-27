#!/usr/bin/env bash
# Builds the small OpenCV the scanner's C++ pixel code links against (#832).
#
# The full OpenCV Android SDK shipped every module (dnn, gapi, ml, video, Java bindings and
# more) in a 24.7 MB libopencv_java4.so. The scanner calls a handful of functions from core,
# imgproc, calib3d, photo and imgcodecs (JPEG and PNG only), so this builds those modules from
# the same 4.14.0 source, with the SDK's own HALs (carotene, KleidiCV) and CPU dispatch, as
# static libraries. The scanner's JNI libraries link them with --gc-sections, so only the code
# they reach ships (about 7.5 MB in all instead of 24.7 MB).
#
# Usage: build_android_opencv.sh <output-dir>
#   ANDROID_NDK_HOME (or ANDROID_NDK_ROOT)  the NDK to build with (required)
#   OPENCV_SOURCE_TARBALL  a local copy of the pinned source archive (optional; downloaded
#                          otherwise). Either way its SHA-256 must match.
#   OPENCV_KLEIDICV=OFF    only for an offline local build: OpenCV downloads the KleidiCV HAL
#                          (md5-pinned by OpenCV) from gitlab.arm.com at configure time. CI and
#                          releases always build with it, as the SDK did.
#
# The source is the unmodified OpenCV 4.14.0 tree inside the opencv-python-headless 4.14.0.94
# source archive on PyPI (its opencv/ folder): a pinned, immutable file with a published SHA-256.
#
# The output holds include/, lib/arm64-v8a/*.a (OpenCV modules and the third-party archives
# they need) and a stamp of the inputs; a matching stamp skips the build.
set -euo pipefail

VERSION=4.14.0
URL="https://files.pythonhosted.org/packages/67/8a/51ff1c6287be0b6cd3070cf095875da4ff7d6eda38507e6ada5608786a78/opencv_python_headless-4.14.0.94.tar.gz"
SHA256=4afa2ea1214453648be88259f035712454faa9039b686de7753569ba8eec1577
KLEIDICV=${OPENCV_KLEIDICV:-ON}
ABI=arm64-v8a
API=21

out=${1:?usage: build_android_opencv.sh <output-dir>}
ndk=${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}
[[ -n "$ndk" && -f "$ndk/build/cmake/android.toolchain.cmake" ]] || { echo "Set ANDROID_NDK_HOME to an NDK" >&2; exit 1; }

here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
stamp="$VERSION $SHA256 kleidicv=$KLEIDICV $(sha256sum "$here/build_android_opencv.sh" | cut -c1-64) $(basename "$ndk")"
if [[ -f "$out/stamp" && "$(cat "$out/stamp")" == "$stamp" && -f "$out/lib/$ABI/libopencv_core.a" ]]; then
  echo "OpenCV $VERSION already built in $out"
  exit 0
fi

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
tarball=${OPENCV_SOURCE_TARBALL:-}
if [[ -z "$tarball" ]]; then
  tarball="$work/opencv.tar.gz"
  curl -fsSL --retry 4 -o "$tarball" "$URL"
fi
echo "$SHA256  $tarball" | sha256sum -c - >/dev/null || { echo "OpenCV source archive does not match the pinned SHA-256" >&2; exit 1; }
mkdir "$work/src"
tar xzf "$tarball" -C "$work/src" --strip-components=2 "opencv_python_headless-4.14.0.94/opencv"

cmake -S "$work/src" -B "$work/build" -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=$ABI -DANDROID_PLATFORM=android-$API -DANDROID_STL=c++_static \
  -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON \
  -DCMAKE_BUILD_TYPE=Release -DCMAKE_INSTALL_PREFIX="$work/install" \
  -DBUILD_SHARED_LIBS=OFF -DBUILD_opencv_world=OFF \
  -DBUILD_LIST=core,imgproc,calib3d,photo,imgcodecs  -DWITH_ANDROID_NATIVE_CAMERA=OFF \
  -DBUILD_ANDROID_PROJECTS=OFF -DBUILD_ANDROID_EXAMPLES=OFF -DBUILD_JAVA=OFF -DBUILD_FAT_JAVA_LIB=OFF \
  -DBUILD_TESTS=OFF -DBUILD_PERF_TESTS=OFF -DBUILD_EXAMPLES=OFF -DBUILD_DOCS=OFF -DBUILD_opencv_apps=OFF \
  -DWITH_JPEG=ON -DBUILD_JPEG=ON -DWITH_PNG=ON -DBUILD_PNG=ON -DBUILD_ZLIB=OFF \
  -DWITH_WEBP=OFF -DWITH_TIFF=OFF -DWITH_JASPER=OFF -DWITH_OPENJPEG=OFF -DWITH_OPENEXR=OFF \
  -DWITH_AVIF=OFF -DWITH_IMGCODEC_GIF=OFF -DWITH_IMGCODEC_HDR=OFF -DWITH_IMGCODEC_SUNRASTER=OFF \
  -DWITH_IMGCODEC_PXM=OFF -DWITH_IMGCODEC_PFM=OFF \
  -DWITH_OPENCL=OFF -DWITH_TBB=OFF -DWITH_ITT=OFF -DWITH_PROTOBUF=OFF -DWITH_ADE=OFF -DWITH_FLATBUFFERS=OFF \
  -DWITH_ANDROID_MEDIANDK=OFF -DWITH_IPP=OFF -DWITH_EIGEN=OFF -DWITH_LAPACK=OFF \
  -DWITH_CAROTENE=ON -DWITH_KLEIDICV=$KLEIDICV -DOPENCV_ALGO_HINT_DEFAULT=ALGO_HINT_ACCURATE \
  -DCPU_BASELINE=DETECT -DCPU_DISPATCH="NEON_FP16;NEON_BF16;NEON_DOTPROD" \
  -DOPENCV_GENERATE_PKGCONFIG=OFF -DINSTALL_CREATE_DISTRIB=OFF \
  >"$work/configure.log" 2>&1 \
  || { tail -50 "$work/configure.log" >&2; exit 1; }
cmake --build "$work/build" --target install -j"$(nproc)" >"$work/build.log" || { tail -80 "$work/build.log" >&2; exit 1; }

rm -rf "$out"
mkdir -p "$out/lib/$ABI"
cp -r "$work/install/sdk/native/jni/include" "$out/include"
cp "$work/install/sdk/native/staticlibs/$ABI"/*.a "$work/install/sdk/native/3rdparty/libs/$ABI"/*.a "$out/lib/$ABI/"
echo "$stamp" >"$out/stamp"
echo "Built OpenCV $VERSION into $out: $(cd "$out/lib/$ABI" && ls | tr '\n' ' ')"
