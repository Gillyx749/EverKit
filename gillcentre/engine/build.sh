#!/bin/sh
# Builds the AI engine, llama.cpp's own server, as one program for arm64 Android.
# Usage: gillcentre/engine/build.sh <llama.cpp source> <Android NDK> <empty work folder>
# Used for 0.18.0: the copy inside llama-cpp-python 0.3.38 from PyPI (llama_cpp_python-0.3.38.tar.gz,
# SHA-256 0570c9736b5e2a239b651da18687238eeba7fc2369dcdfd8cbb009dc1321e23f), with NDK r28c.
# It has no TLS and no web page in it, needs dot product and half precision instructions (phones from about 2018), and is
# named like a library because Android only runs programs from the app's library folder.
set -e
src=$1; ndk=$2; out=$3; here=$(cd "$(dirname "$0")" && pwd)
cmake -G Ninja -S "$src" -B "$out" -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 \
  -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF -DGGML_NATIVE=OFF -DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod+fp16 -DGGML_OPENMP=OFF \
  -DGGML_LLAMAFILE=OFF -DLLAMA_OPENSSL=OFF -DLLAMA_CURL=OFF -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_EXAMPLES=OFF -DLLAMA_BUILD_UI=OFF \
  -DLLAMA_USE_PREBUILT_UI=OFF -DLLAMA_BUILD_SERVER=ON -DLLAMA_BUILD_NUMBER=0
ninja -C "$out" llama-server
"$ndk"/toolchains/llvm/prebuilt/*/bin/llvm-strip -o "$here/../src/main/jniLibs/arm64-v8a/libllama-server.so" "$out/bin/llama-server"
