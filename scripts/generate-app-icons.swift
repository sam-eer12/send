#!/usr/bin/env swift
import AppKit
import Foundation

// MARK: - Helpers

func fail(_ message: String) -> Never {
    fputs("error: \(message)\n", stderr)
    exit(1)
}

func makeBitmap(pixels: Int) -> NSBitmapImageRep {
    guard let rep = NSBitmapImageRep(
        bitmapDataPlanes: nil,
        pixelsWide: pixels,
        pixelsHigh: pixels,
        bitsPerSample: 8,
        samplesPerPixel: 4,
        hasAlpha: true,
        isPlanar: false,
        colorSpaceName: .deviceRGB,
        bytesPerRow: 0,
        bitsPerPixel: 0
    ) else {
        fail("Failed to allocate \(pixels)x\(pixels) NSBitmapImageRep")
    }
    // Pin point size to exact pixel size so display backingScaleFactor never alters output pixels.
    rep.size = NSSize(width: pixels, height: pixels)
    return rep
}

func writePNG(_ rep: NSBitmapImageRep, to url: URL) throws {
    guard let pngData = rep.representation(using: .png, properties: [:]) else {
        fail("Failed to encode PNG for \(url.path)")
    }
    try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
    try pngData.write(to: url, options: .atomic)
}

func drawBitmap(pixels: Int, _ body: (_ context: CGContext, _ size: CGFloat) -> Void) -> NSBitmapImageRep {
    let rep = makeBitmap(pixels: pixels)
    guard let gfx = NSGraphicsContext(bitmapImageRep: rep) else {
        fail("Failed to create NSGraphicsContext for \(pixels)x\(pixels)")
    }
    NSGraphicsContext.saveGraphicsState()
    NSGraphicsContext.current = gfx
    let cg = gfx.cgContext
    cg.interpolationQuality = .high
    cg.setShouldAntialias(true)
    cg.setAllowsAntialiasing(true)
    cg.clear(CGRect(x: 0, y: 0, width: pixels, height: pixels))
    body(cg, CGFloat(pixels))
    NSGraphicsContext.restoreGraphicsState()
    return rep
}

func firstRegexMatch(in text: String, pattern: String, group: Int = 0) -> String? {
    guard let regex = try? NSRegularExpression(pattern: pattern, options: [.dotMatchesLineSeparators]) else {
        return nil
    }
    let nsText = text as NSString
    let range = NSRange(location: 0, length: nsText.length)
    guard let match = regex.firstMatch(in: text, options: [], range: range),
          group < match.numberOfRanges,
          match.range(at: group).location != NSNotFound else {
        return nil
    }
    return nsText.substring(with: match.range(at: group))
}

// MARK: - Locate Repository Root & Load SVG

let fm = FileManager.default
let scriptURL = URL(fileURLWithPath: CommandLine.arguments[0]).standardizedFileURL
let cwdURL = URL(fileURLWithPath: fm.currentDirectoryPath).standardizedFileURL
let candidateRoots = [
    cwdURL,
    scriptURL.deletingLastPathComponent().deletingLastPathComponent()
]
guard let repoRoot = candidateRoots.first(where: {
    fm.fileExists(atPath: $0.appendingPathComponent("assets/Logo-Vector.svg").path) &&
        fm.fileExists(atPath: $0.appendingPathComponent("assets/Icon-iOS-Default-1024@1x.png").path)
}) else {
    fail("Could not find assets/Logo-Vector.svg and assets/Icon-iOS-Default-1024@1x.png relative to cwd or script location.")
}

let exportedIconURL = repoRoot.appendingPathComponent("assets/Icon-iOS-Default-1024@1x.png")
guard let exportedIconImage = NSImage(contentsOf: exportedIconURL) else {
    fail("Could not load \(exportedIconURL.path)")
}

let svgURL = repoRoot.appendingPathComponent("assets/Logo-Vector.svg")
let svgText: String
do {
    svgText = try String(contentsOf: svgURL, encoding: .utf8)
} catch {
    fail("Could not read \(svgURL.path): \(error)")
}

guard let backgroundRect = firstRegexMatch(in: svgText, pattern: "<rect\\s+id=\"background\"[^>]*/>"),
      let silhouettePathD = firstRegexMatch(
        in: svgText,
        pattern: "<clipPath\\s+id=\"silhouette\"[^>]*>\\s*<path\\s+d=\"([^\"]+)\"[^>]*/>\\s*</clipPath>",
        group: 1
      ) else {
    fail("Unexpected SVG structure in assets/Logo-Vector.svg")
}

let foregroundSVG = svgText.replacingOccurrences(of: backgroundRect, with: "")

func loadSVGImage(from string: String, label: String) -> NSImage {
    guard let data = string.data(using: .utf8),
          let image = NSImage(data: data) else {
        fail("AppKit failed to parse \(label) SVG")
    }
    return image
}

let foregroundImage = loadSVGImage(from: foregroundSVG, label: "foreground")

// MARK: - macOS AppIcon Generation

let xcassetsURL = repoRoot.appendingPathComponent("mac/CompanionApp/Assets.xcassets", isDirectory: true)
let appIconSetURL = xcassetsURL.appendingPathComponent("AppIcon.appiconset", isDirectory: true)

try fm.createDirectory(at: appIconSetURL, withIntermediateDirectories: true)

let rootContentsJSON = """
{
  "info" : {
    "author" : "xcode",
    "version" : 1
  }
}
"""
try Data(rootContentsJSON.utf8).write(to: xcassetsURL.appendingPathComponent("Contents.json"), options: .atomic)

struct MacIconSpec {
    let sizePt: Int
    let scale: Int
    var filename: String {
        scale == 1 ? "icon_\(sizePt)x\(sizePt).png" : "icon_\(sizePt)x\(sizePt)@2x.png"
    }
    var pixels: Int { sizePt * scale }
}

let macSpecs: [MacIconSpec] = [
    MacIconSpec(sizePt: 16, scale: 1),
    MacIconSpec(sizePt: 16, scale: 2),
    MacIconSpec(sizePt: 32, scale: 1),
    MacIconSpec(sizePt: 32, scale: 2),
    MacIconSpec(sizePt: 128, scale: 1),
    MacIconSpec(sizePt: 128, scale: 2),
    MacIconSpec(sizePt: 256, scale: 1),
    MacIconSpec(sizePt: 256, scale: 2),
    MacIconSpec(sizePt: 512, scale: 1),
    MacIconSpec(sizePt: 512, scale: 2),
]

func renderMacIcon(pixels: Int) -> NSBitmapImageRep {
    drawBitmap(pixels: pixels) { cg, size in
        // Apple macOS 11-15 squircle proportions on a 1024px grid: 824x824 tile centered on canvas.
        let tileSide = size * (824.0 / 1024.0)
        let origin = (size - tileSide) * 0.5
        let tileRect = CGRect(x: origin, y: origin, width: tileSide, height: tileSide)

        cg.saveGState()
        if pixels >= 32 {
            cg.setShadow(
                offset: CGSize(width: 0, height: -size * 0.0117),
                blur: size * 0.0156,
                color: NSColor(calibratedWhite: 0.0, alpha: 0.28).cgColor
            )
        }
        exportedIconImage.draw(
            in: tileRect,
            from: NSRect(origin: .zero, size: exportedIconImage.size),
            operation: .sourceOver,
            fraction: 1.0
        )
        cg.restoreGState()
    }
}

for spec in macSpecs {
    let rep = renderMacIcon(pixels: spec.pixels)
    try writePNG(rep, to: appIconSetURL.appendingPathComponent(spec.filename))
}

let appIconEntries = macSpecs.map { spec in
    """
        {
          "filename" : "\(spec.filename)",
          "idiom" : "mac",
          "scale" : "\(spec.scale)x",
          "size" : "\(spec.sizePt)x\(spec.sizePt)"
        }
    """
}.joined(separator: ",\n")

let appIconContentsJSON = """
{
  "images" : [
\(appIconEntries)
  ],
  "info" : {
    "author" : "xcode",
    "version" : 1
  }
}
"""
try Data(appIconContentsJSON.utf8).write(to: appIconSetURL.appendingPathComponent("Contents.json"), options: .atomic)

// MARK: - Android Mipmap & Adaptive Icon Generation

let androidResURL = repoRoot.appendingPathComponent("android/app/src/main/res", isDirectory: true)

struct AndroidDensity {
    let name: String
    let adaptivePx: Int
    let legacyPx: Int
}

let densities: [AndroidDensity] = [
    AndroidDensity(name: "mdpi", adaptivePx: 108, legacyPx: 48),
    AndroidDensity(name: "hdpi", adaptivePx: 162, legacyPx: 72),
    AndroidDensity(name: "xhdpi", adaptivePx: 216, legacyPx: 96),
    AndroidDensity(name: "xxhdpi", adaptivePx: 324, legacyPx: 144),
    AndroidDensity(name: "xxxhdpi", adaptivePx: 432, legacyPx: 192),
]

func drawCentered(_ image: NSImage, scale: CGFloat, canvasSize: CGFloat) {
    let side = canvasSize * scale
    let origin = (canvasSize - side) * 0.5
    image.draw(
        in: NSRect(x: origin, y: origin, width: side, height: side),
        from: NSRect(origin: .zero, size: image.size),
        operation: .sourceOver,
        fraction: 1.0
    )
}

func drawIconComposerBackground(cg: CGContext, size: CGFloat) {
    let colorSpace = CGColorSpaceCreateDeviceRGB()
    let topColor = CGColor(colorSpace: colorSpace, components: [0.106, 0.271, 0.787, 1.0])!
    let midColor = CGColor(colorSpace: colorSpace, components: [0.058, 0.172, 0.572, 1.0])!
    let bottomColor = CGColor(colorSpace: colorSpace, components: [0.039, 0.133, 0.346, 1.0])!

    if let linearGradient = CGGradient(
        colorsSpace: colorSpace,
        colors: [topColor, midColor, bottomColor] as CFArray,
        locations: [0.0, 0.5, 1.0]
    ) {
        cg.drawLinearGradient(
            linearGradient,
            start: CGPoint(x: 0, y: size),
            end: CGPoint(x: 0, y: 0),
            options: [.drawsBeforeStartLocation, .drawsAfterEndLocation]
        )
    }

    let vignetteInner = CGColor(colorSpace: colorSpace, components: [4.0 / 255.0, 14.0 / 255.0, 51.0 / 255.0, 0.0])!
    let vignetteOuter = CGColor(colorSpace: colorSpace, components: [4.0 / 255.0, 14.0 / 255.0, 51.0 / 255.0, 0.36])!
    if let vignetteGradient = CGGradient(
        colorsSpace: colorSpace,
        colors: [vignetteInner, vignetteOuter] as CFArray,
        locations: [0.0, 1.0]
    ) {
        let center = CGPoint(x: size * 0.5, y: size * 0.5)
        cg.drawRadialGradient(
            vignetteGradient,
            startCenter: center,
            startRadius: size * 0.28,
            endCenter: center,
            endRadius: size * 0.72,
            options: [.drawsAfterEndLocation]
        )
    }
}

func drawShadowedForeground(cg: CGContext, size: CGFloat, scale: CGFloat) {
    cg.saveGState()
    cg.setShadow(
        offset: CGSize(width: 0, height: -size * 0.012),
        blur: size * 0.030,
        color: NSColor(calibratedWhite: 0.0, alpha: 0.36).cgColor
    )
    drawCentered(foregroundImage, scale: scale, canvasSize: size)
    cg.restoreGState()
}

for density in densities {
    let mipmapDir = androidResURL.appendingPathComponent("mipmap-\(density.name)", isDirectory: true)

    let bgRep = drawBitmap(pixels: density.adaptivePx) { cg, size in
        drawIconComposerBackground(cg: cg, size: size)
    }
    try writePNG(bgRep, to: mipmapDir.appendingPathComponent("ic_launcher_background.png"))

    let fgRep = drawBitmap(pixels: density.adaptivePx) { cg, size in
        // 0.58 scale keeps the Kin glyph cleanly inside Android's 66dp safe zone and 72dp circle mask.
        drawShadowedForeground(cg: cg, size: size, scale: 0.58)
    }
    try writePNG(fgRep, to: mipmapDir.appendingPathComponent("ic_launcher_foreground.png"))

    let legacyRep = drawBitmap(pixels: density.legacyPx) { _, size in
        exportedIconImage.draw(
            in: NSRect(x: 0, y: 0, width: size, height: size),
            from: NSRect(origin: .zero, size: exportedIconImage.size),
            operation: .sourceOver,
            fraction: 1.0
        )
    }
    try writePNG(legacyRep, to: mipmapDir.appendingPathComponent("ic_launcher.png"))

    let roundRep = drawBitmap(pixels: density.legacyPx) { cg, size in
        let circleRect = NSRect(x: 0, y: 0, width: size, height: size)
        let clip = NSBezierPath(ovalIn: circleRect)
        NSGraphicsContext.saveGraphicsState()
        clip.addClip()
        drawIconComposerBackground(cg: cg, size: size)
        drawShadowedForeground(cg: cg, size: size, scale: 0.76)
        NSGraphicsContext.restoreGraphicsState()
    }
    try writePNG(roundRep, to: mipmapDir.appendingPathComponent("ic_launcher_round.png"))
}

// MARK: - Android Adaptive XML & Monochrome/Status Vectors

let anydpiDir = androidResURL.appendingPathComponent("mipmap-anydpi-v26", isDirectory: true)
try fm.createDirectory(at: anydpiDir, withIntermediateDirectories: true)

let adaptiveXML = """
<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@mipmap/ic_launcher_background" />
    <foreground android:drawable="@mipmap/ic_launcher_foreground" />
    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />
</adaptive-icon>
"""
try Data(adaptiveXML.utf8).write(to: anydpiDir.appendingPathComponent("ic_launcher.xml"), options: .atomic)
try Data(adaptiveXML.utf8).write(to: anydpiDir.appendingPathComponent("ic_launcher_round.xml"), options: .atomic)

let drawableDir = androidResURL.appendingPathComponent("drawable", isDirectory: true)
try fm.createDirectory(at: drawableDir, withIntermediateDirectories: true)

let monochromeXML = """
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="1024"
    android:viewportHeight="1024">
    <group
        android:pivotX="512"
        android:pivotY="512"
        android:scaleX="0.58"
        android:scaleY="0.58">
        <path
            android:fillColor="#FFFFFF"
            android:pathData="\(silhouettePathD)" />
    </group>
</vector>
"""
try Data(monochromeXML.utf8).write(to: drawableDir.appendingPathComponent("ic_launcher_monochrome.xml"), options: .atomic)

let statusIconXML = """
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp"
    android:height="24dp"
    android:viewportWidth="1024"
    android:viewportHeight="1024">
    <group
        android:pivotX="512"
        android:pivotY="512"
        android:scaleX="0.92"
        android:scaleY="0.92">
        <path
            android:fillColor="#FFFFFF"
            android:pathData="\(silhouettePathD)" />
    </group>
</vector>
"""
try Data(statusIconXML.utf8).write(to: drawableDir.appendingPathComponent("ic_stat_kin.xml"), options: .atomic)

print("Generated macOS AppIcon (\(macSpecs.count) PNGs) and Android launcher/notification icons successfully.")
