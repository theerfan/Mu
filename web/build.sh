#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
mkdir -p dist
"${WASI_SDK_PATH:?Set WASI_SDK_PATH to the WASI SDK directory}/bin/clang++" \
  -std=c++17 -O3 -flto -fno-exceptions -mexec-model=reactor -Wl,--strip-all \
  -Icore/include -Idsp/include core/src/practice.cpp core/src/synth.cpp core/src/vocal.cpp \
  dsp/src/gdsp.cpp web/engine.cpp -o dist/engine.wasm
node web/build.mjs
