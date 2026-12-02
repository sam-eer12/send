#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CONFIGURATION="Release"
RUST_FLAG="--release"
SIGN_IDENTITY="${SIGN_IDENTITY:--}"

while [[ $# -gt 0 ]]; do
  case "$1" in
    --debug)
      CONFIGURATION="Debug"
      RUST_FLAG="--debug"
      shift
      ;;
    --release)
      CONFIGURATION="Release"
      RUST_FLAG="--release"
      shift
      ;;
    *)
      echo "Unknown argument: $1" >&2
      echo "Usage: $0 [--debug|--release]" >&2
      exit 1
      ;;
  esac
done

echo "==> Building companion-core XCFramework ($CONFIGURATION)"
"$ROOT_DIR/scripts/build-rust-macos.sh" "$RUST_FLAG"

TMP_DERIVED="$(mktemp -d)"
TMP_DMG_STAGE="$(mktemp -d)"
trap 'rm -rf "$TMP_DERIVED" "$TMP_DMG_STAGE"' EXIT

echo "==> Building Companion.app ($CONFIGURATION)"
xcodebuild \
  -project "$ROOT_DIR/mac/Companion.xcodeproj" \
  -scheme Companion \
  -configuration "$CONFIGURATION" \
  -destination 'platform=macOS,arch=arm64' \
  -derivedDataPath "$TMP_DERIVED" \
  CODE_SIGNING_ALLOWED=NO \
  build

BUILT_APP="$TMP_DERIVED/Build/Products/$CONFIGURATION/Companion.app"
if [[ ! -d "$BUILT_APP" ]]; then
  echo "Expected Companion.app not found at $BUILT_APP" >&2
  exit 1
fi

DIST_DIR="$ROOT_DIR/dist"
OUT_APP="$DIST_DIR/Companion.app"
OUT_ZIP="$DIST_DIR/AndroidMacCompanion-macos-arm64.zip"
OUT_DMG="$DIST_DIR/AndroidMacCompanion-macos-arm64.dmg"

rm -rf "$OUT_APP" "$OUT_ZIP" "$OUT_DMG"
mkdir -p "$DIST_DIR"
cp -R "$BUILT_APP" "$OUT_APP"

# Self-signed distribution builds cannot carry an Apple provisioning profile for
# restricted com.apple.security.application-groups; remove the App Group-backed
# widget extension so AMFI never rejects the app at launch. Personal Team Xcode
# builds retain the widget.
WIDGET_APPEX="$OUT_APP/Contents/PlugIns/CompanionWidgetExtension.appex"
if [[ -d "$WIDGET_APPEX" ]]; then
  echo "==> Removing App-Group widget extension for self-signed distribution"
  rm -rf "$WIDGET_APPEX"
  if [[ -d "$OUT_APP/Contents/PlugIns" ]] && [[ -z "$(ls -A "$OUT_APP/Contents/PlugIns")" ]]; then
    rmdir "$OUT_APP/Contents/PlugIns"
  fi
fi

ENTITLEMENTS="$ROOT_DIR/mac/CompanionApp/CompanionSelfSigned.entitlements"
echo "==> Signing Companion.app with identity: $SIGN_IDENTITY"
codesign --force --deep --sign "$SIGN_IDENTITY" --entitlements "$ENTITLEMENTS" "$OUT_APP"

echo "==> Verifying signature"
codesign --verify --deep --strict --verbose=2 "$OUT_APP"

echo "==> Creating ZIP archive"
ditto -c -k --sequesterRsrc --keepParent "$OUT_APP" "$OUT_ZIP"

echo "==> Creating DMG image"
cp -R "$OUT_APP" "$TMP_DMG_STAGE/Companion.app"
ln -s /Applications "$TMP_DMG_STAGE/Applications"
hdiutil create \
  -volname "Android-Mac Companion" \
  -srcfolder "$TMP_DMG_STAGE" \
  -ov \
  -format UDZO \
  "$OUT_DMG" >/dev/null

echo ""
echo "==> Self-signed macOS package ready:"
echo "    App: $OUT_APP"
echo "    ZIP: $OUT_ZIP"
echo "    DMG: $OUT_DMG"
echo ""
echo "First-launch note for recipients (self-signed, non-notarized):"
echo "  1. Move Companion.app to /Applications."
echo "  2. If macOS Gatekeeper blocks launch, open System Settings -> Privacy & Security -> Open Anyway,"
echo "     or run: xattr -dr com.apple.quarantine /Applications/Companion.app"
