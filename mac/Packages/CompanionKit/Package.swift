// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "CompanionKit",
    platforms: [
        .macOS(.v15)
    ],
    products: [
        .library(
            name: "CompanionShared",
            targets: ["CompanionShared"]
        ),
        .library(
            name: "CompanionKit",
            targets: ["CompanionKit"]
        ),
    ],
    targets: [
        .binaryTarget(
            name: "CompanionCoreFFI",
            path: "../../Frameworks/CompanionCoreFFI.xcframework"
        ),
        .target(
            name: "CompanionCoreBindings",
            dependencies: ["CompanionCoreFFI"],
            swiftSettings: [
                .swiftLanguageMode(.v5)
            ],
            linkerSettings: [
                .linkedFramework("Security"),
                .linkedFramework("SystemConfiguration"),
                .linkedFramework("AppKit")
            ]
        ),
        .target(
            name: "CompanionShared",
            dependencies: [],
            linkerSettings: [
                .linkedFramework("IOKit")
            ]
        ),
        .target(
            name: "CompanionKit",
            dependencies: ["CompanionShared", "CompanionCoreBindings"],
            swiftSettings: [
                .swiftLanguageMode(.v5)
            ],
            linkerSettings: [
                .linkedFramework("IOKit"),
                .linkedFramework("SystemConfiguration")
            ]
        ),
        .testTarget(
            name: "CompanionKitTests",
            dependencies: ["CompanionShared", "CompanionKit"],
            swiftSettings: [
                .swiftLanguageMode(.v5)
            ]
        ),
    ]
)
