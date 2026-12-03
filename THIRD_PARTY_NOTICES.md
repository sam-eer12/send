# Third-Party Notices

This repository embeds and builds on the following third-party software:

## Ferry (`third_party/ferry`)

- **Source:** https://github.com/cloudwalkerlabs/ferryapp
- **Pinned Commit:** `11a54892cc8c5d7c583d2dce1f3e2c194d3545b8`
- **License:** MIT

```text
MIT License

Copyright (c) 2026 fanchao

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## KDE Connect Protocol v8 Compatibility

Both the macOS Rust engine (`engine/companion-core` via Ferry) and the Android Kotlin protocol module (`android/core-protocol`) implement interoperability with KDE Connect protocol v8 packet schemas (`https://github.com/KDE/kdeconnect-meta/blob/work/protocol-schemas/protocol.md`).

## Google Material Symbols

- **Source:** https://fonts.google.com/icons (Material Symbols Outlined)
- **Icons Included:** `computer`, `computer_arrow_up`, `file_open`, `file_copy`, `search`, `more_vert`
- **License:** Apache License 2.0

## Kyant0 / AndroidLiquidGlass (`io.github.kyant0:backdrop`, `io.github.kyant0:shapes`)

- **Source:** https://github.com/Kyant0/AndroidLiquidGlass
- **License:** Apache License 2.0

## Dependency Licenses

Additional Rust, Swift, and Android/Kotlin dependencies are resolved through Cargo, Swift Package Manager, and Gradle respectively. Run `cargo metadata --manifest-path engine/Cargo.toml` or inspect the Cargo/Gradle lockfiles and dependency manifests for full transitive license metadata prior to public distribution.
