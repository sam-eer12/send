#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MANIFEST_PATH="$ROOT_DIR/engine/Cargo.toml"
TARGET="aarch64-apple-darwin"
PROFILE="debug"
CARGO_FLAGS=()

while [[ $# -gt 0 ]]; do
  case "$1" in
    --release)
      PROFILE="release"
      CARGO_FLAGS+=(--release)
      shift
      ;;
    --debug)
      PROFILE="debug"
      shift
      ;;
    *)
      echo "Unknown argument: $1" >&2
      echo "Usage: $0 [--debug|--release]" >&2
      exit 1
      ;;
  esac
done

if [[ -z "${CARGO_HTTP_CAINFO:-}" && -n "${SSL_CERT_FILE:-}" ]]; then
  export CARGO_HTTP_CAINFO="$SSL_CERT_FILE"
fi
export MACOSX_DEPLOYMENT_TARGET="${MACOSX_DEPLOYMENT_TARGET:-15.0}"

echo "==> Building companion-core ($PROFILE, $TARGET)"
cargo build --manifest-path "$MANIFEST_PATH" --target "$TARGET" ${CARGO_FLAGS[@]+"${CARGO_FLAGS[@]}"} -p companion-core

TARGET_DIR="$ROOT_DIR/engine/target/$TARGET/$PROFILE"
DYLIB_PATH="$TARGET_DIR/libcompanion_core.dylib"
STATICLIB_PATH="$TARGET_DIR/libcompanion_core.a"

if [[ ! -f "$DYLIB_PATH" || ! -f "$STATICLIB_PATH" ]]; then
  echo "Expected built libraries not found in $TARGET_DIR" >&2
  exit 1
fi

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

BINDINGS_DIR="$TMP_DIR/bindings"
HEADERS_DIR="$TMP_DIR/headers"
mkdir -p "$BINDINGS_DIR" "$HEADERS_DIR"

echo "==> Generating Swift UniFFI bindings"
(cd "$ROOT_DIR/engine" && cargo run -p companion-core --bin uniffi-bindgen -- \
  generate --library "$DYLIB_PATH" --language swift --out-dir "$BINDINGS_DIR")

SWIFT_DEST_DIR="$ROOT_DIR/mac/Packages/CompanionKit/Sources/CompanionCoreBindings"
mkdir -p "$SWIFT_DEST_DIR"
cp "$BINDINGS_DIR/companion_core.swift" "$SWIFT_DEST_DIR/companion_core.swift"

cp "$BINDINGS_DIR/companion_coreFFI.h" "$HEADERS_DIR/companion_coreFFI.h"
cp "$BINDINGS_DIR/companion_coreFFI.modulemap" "$HEADERS_DIR/module.modulemap"

XCFRAMEWORK_PATH="$ROOT_DIR/mac/Frameworks/CompanionCoreFFI.xcframework"
rm -rf "$XCFRAMEWORK_PATH"
mkdir -p "$(dirname "$XCFRAMEWORK_PATH")"

echo "==> Creating CompanionCoreFFI.xcframework"
xcodebuild -create-xcframework \
  -library "$STATICLIB_PATH" \
  -headers "$HEADERS_DIR" \
  -output "$XCFRAMEWORK_PATH"

echo "==> Done:"
echo "    Swift bindings: $SWIFT_DEST_DIR/companion_core.swift"
echo "    XCFramework:    $XCFRAMEWORK_PATH"
