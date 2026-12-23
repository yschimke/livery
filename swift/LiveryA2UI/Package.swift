// swift-tools-version:6.1
// LiveryA2UI: Livery contracts as components in A2UI's SwiftUI renderer (docs/A2UI.md). Its own
// package because that renderer needs iOS 17 and macOS 14, while Livery itself supports iOS 15.
import PackageDescription

let package = Package(
  name: "LiveryA2UI",
  platforms: [.iOS(.v17), .macOS(.v14)],
  products: [.library(name: "LiveryA2UI", targets: ["LiveryA2UI"])],
  dependencies: [
    // Named, so the products below resolve whatever directory the checkout is in. (This folder can't
    // be called A2UI: SwiftPM would take it for the a2ui package.)
    .package(name: "Livery", path: "../.."),
    .package(url: "https://github.com/a2ui-project/a2ui", .upToNextMinor(from: "0.14.0")),
    .package(url: "https://github.com/ajevans99/swift-json-schema", .upToNextMinor(from: "0.13.1")),
  ],
  targets: [
    .target(
      name: "LiveryA2UI",
      dependencies: [
        .product(name: "Livery", package: "Livery"),
        .product(name: "LiveryUI", package: "Livery"),
        .product(name: "LiveryRcNativePlayer", package: "Livery"),
        .product(name: "A2UISwiftCore", package: "a2ui"),
        .product(name: "A2UISwiftUI", package: "a2ui"),
        .product(name: "JSONSchema", package: "swift-json-schema"),
        .product(name: "OrderedJSON", package: "swift-json-schema"),
      ]
    ),
    // Reads ../../conformance through #filePath, as Livery's own tests do.
    .testTarget(
      name: "LiveryA2UITests",
      dependencies: [
        "LiveryA2UI",
        .product(name: "BasicCatalog", package: "a2ui"),
        .product(name: "BasicCatalogSwiftUI", package: "a2ui"),
      ]
    ),
  ]
)
