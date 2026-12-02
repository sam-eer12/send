#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
if [[ -z "${CARGO_HTTP_CAINFO:-}" && -n "${SSL_CERT_FILE:-}" ]]; then
  export CARGO_HTTP_CAINFO="$SSL_CERT_FILE"
fi

echo "==> Building Rust interop_peer example"
cargo build --manifest-path "$ROOT_DIR/engine/Cargo.toml" -p companion-core --example interop_peer

BIN_PATH="$ROOT_DIR/engine/target/debug/examples/interop_peer"
if [[ ! -x "$BIN_PATH" ]]; then
  echo "Expected binary not found at $BIN_PATH" >&2
  exit 1
fi

echo "==> Running Kotlin <-> Rust Ferry LAN interop test"
"$ROOT_DIR/android/gradlew" -p "$ROOT_DIR/android" :core-protocol:test \
  --tests "com.androidmac.companion.protocol.FerryInteropTest" \
  --rerun-tasks \
  -Dferry.interop.bin="$BIN_PATH"
