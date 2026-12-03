import SwiftUI

enum KinPalette {
    static let cobalt = Color(red: 0.298, green: 0.482, blue: 1.0)
    static let indigo = Color(red: 0.424, green: 0.361, blue: 0.906)
    static let cyan = Color(red: 0.0, green: 0.847, blue: 1.0)
    static let emerald = Color(red: 0.188, green: 0.820, blue: 0.345)
    static let amber = Color(red: 1.0, green: 0.624, blue: 0.039)
    static let rose = Color(red: 1.0, green: 0.271, blue: 0.227)

    static let avatarGradient = LinearGradient(
        colors: [cobalt, indigo],
        startPoint: .topLeading,
        endPoint: .bottomTrailing
    )
}

struct KinGlassContainer<Content: View>: View {
    private let spacing: CGFloat
    private let content: () -> Content

    init(spacing: CGFloat = 12, @ViewBuilder content: @escaping () -> Content) {
        self.spacing = spacing
        self.content = content
    }

    var body: some View {
        #if compiler(>=6.2)
        if #available(macOS 26.0, *) {
            GlassEffectContainer(spacing: spacing) {
                content()
            }
        } else {
            content()
        }
        #else
        content()
        #endif
    }
}

private struct KinGlassSurfaceModifier: ViewModifier {
    let cornerRadius: CGFloat
    let interactive: Bool
    let tint: Color?

    func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        #if compiler(>=6.2)
        if #available(macOS 26.0, *) {
            content
                .glassEffect(resolvedGlass(), in: shape)
        } else {
            fallbackSurface(content: content, shape: shape)
        }
        #else
        fallbackSurface(content: content, shape: shape)
        #endif
    }

    #if compiler(>=6.2)
    @available(macOS 26.0, *)
    private func resolvedGlass() -> Glass {
        var glass: Glass = .regular
        if let tint {
            glass = glass.tint(tint)
        }
        if interactive {
            glass = glass.interactive()
        }
        return glass
    }
    #endif

    @ViewBuilder
    private func fallbackSurface(content: Content, shape: RoundedRectangle) -> some View {
        content
            .background {
                shape
                    .fill(.ultraThinMaterial)
                    .overlay {
                        if let tint {
                            shape.fill(tint.opacity(0.18))
                        }
                    }
            }
            .overlay {
                shape.strokeBorder(Color.white.opacity(0.18), lineWidth: 1)
            }
            .clipShape(shape)
            .shadow(color: .black.opacity(0.24), radius: 14, x: 0, y: 6)
    }
}

private struct KinGlassCapsuleModifier: ViewModifier {
    let interactive: Bool
    let tint: Color?

    func body(content: Content) -> some View {
        let shape = Capsule()
        #if compiler(>=6.2)
        if #available(macOS 26.0, *) {
            content
                .glassEffect(resolvedGlass(), in: shape)
        } else {
            fallbackCapsule(content: content, shape: shape)
        }
        #else
        fallbackCapsule(content: content, shape: shape)
        #endif
    }

    #if compiler(>=6.2)
    @available(macOS 26.0, *)
    private func resolvedGlass() -> Glass {
        var glass: Glass = .regular
        if let tint {
            glass = glass.tint(tint)
        }
        if interactive {
            glass = glass.interactive()
        }
        return glass
    }
    #endif

    @ViewBuilder
    private func fallbackCapsule(content: Content, shape: Capsule) -> some View {
        content
            .background {
                shape
                    .fill(.ultraThinMaterial)
                    .overlay {
                        if let tint {
                            shape.fill(tint.opacity(0.22))
                        }
                    }
            }
            .overlay {
                shape.strokeBorder(Color.white.opacity(0.18), lineWidth: 1)
            }
            .clipShape(shape)
    }
}

extension View {
    func kinGlassSurface(
        cornerRadius: CGFloat = 16,
        interactive: Bool = false,
        tint: Color? = nil
    ) -> some View {
        modifier(KinGlassSurfaceModifier(cornerRadius: cornerRadius, interactive: interactive, tint: tint))
    }

    func kinGlassCapsule(
        interactive: Bool = false,
        tint: Color? = nil
    ) -> some View {
        modifier(KinGlassCapsuleModifier(interactive: interactive, tint: tint))
    }
}
