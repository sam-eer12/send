#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TARGET="aarch64-linux-android"

echo "==> Milestone 0 #3: Android Rust transport gate check ($TARGET)"

if ! command -v rustup >/dev/null 2>&1; then
  echo "rustup not found on PATH." >&2
  exit 1
fi

if ! rustup target list --installed | grep -qx "$TARGET"; then
  echo "RESULT: $TARGET rustup target is NOT installed."
  echo "To test compiling the portable Rust subset for Android:"
  echo "  rustup target add $TARGET"
  echo "Note: Ferry currently pulls desktop-oriented crates (e.g. arboard, directories, gethostname)."
  echo "If the gate fails, use the pure-Kotlin :core-protocol peer in android/core-protocol/ per IMPLEMENTATION_PLAN.md."
  exit 0
fi

SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
NDK_DIR="$(ls -1d "$SDK_ROOT"/ndk/* 2>/dev/null | sort -V | tail -n 1 || true)"
if [[ -z "$NDK_DIR" ]]; then
  echo "RESULT: No Android NDK found under $SDK_ROOT/ndk."
  exit 0
fi

echo "Found Android NDK: $NDK_DIR"
TOOLCHAIN_BIN="$NDK_DIR/toolchains/llvm/prebuilt/darwin-x86_64/bin"
if [[ -x "$TOOLCHAIN_BIN/aarch64-linux-android29-clang" ]]; then
  export CC_aarch64_linux_android="$TOOLCHAIN_BIN/aarch64-linux-android29-clang"
  export AR_aarch64_linux_android="$TOOLCHAIN_BIN/llvm-ar"
  export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$TOOLCHAIN_BIN/aarch64-linux-android29-clang"
fi

if [[ -z "${CARGO_HTTP_CAINFO:-}" && -n "${SSL_CERT_FILE:-}" ]]; then
  export CARGO_HTTP_CAINFO="$SSL_CERT_FILE"
fi

set +e
cargo check --manifest-path "$ROOT_DIR/engine/Cargo.toml" --target "$TARGET" -p companion-core
STATUS=$?
set -e

if [[ $STATUS -eq 0 ]]; then
  echo "RESULT: PASS — companion-core compiles for $TARGET."
else
  echo "RESULT: BLOCKED ($STATUS) — Ferry desktop dependencies block $TARGET."
  echo "Per IMPLEMENTATION_PLAN.md Milestone 0 #3, retain the Rust engine on macOS and use android/core-protocol in Kotlin against protocol-fixtures/."
fi
