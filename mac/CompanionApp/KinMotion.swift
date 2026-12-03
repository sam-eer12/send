import SwiftUI

enum KinMotion {
    static func easeOut(_ duration: Double = 0.20) -> Animation {
        .timingCurve(0.23, 1, 0.32, 1, duration: duration)
    }

    static func easeInOut(_ duration: Double = 0.24) -> Animation {
        .timingCurve(0.77, 0, 0.175, 1, duration: duration)
    }

    static func drawer(_ duration: Double = 0.32) -> Animation {
        .timingCurve(0.32, 0.72, 0, 1, duration: duration)
    }

    static var spring: Animation {
        .spring(duration: 0.38, bounce: 0.18)
    }

    static let pressDuration: Double = 0.14
}

struct KinPressButtonStyle: ButtonStyle {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var isHovered = false
    var hoverFill: Color = Color.white.opacity(0.08)
    var cornerRadius: CGFloat = 10

    func makeBody(configuration: Configuration) -> some View {
        let scale: CGFloat = (configuration.isPressed && !reduceMotion) ? 0.97 : 1.0
        configuration.label
            .background {
                if isHovered {
                    RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                        .fill(hoverFill)
                }
            }
            .scaleEffect(scale)
            .opacity(configuration.isPressed && reduceMotion ? 0.8 : 1.0)
            .animation(KinMotion.easeOut(KinMotion.pressDuration), value: configuration.isPressed)
            .onHover { hovering in
                withAnimation(KinMotion.easeOut(0.14)) {
                    isHovered = hovering
                }
            }
    }
}

struct KinRowHoverModifier: ViewModifier {
    @State private var isHovered = false
    var cornerRadius: CGFloat = 12

    func body(content: Content) -> some View {
        content
            .background {
                if isHovered {
                    RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                        .fill(Color.white.opacity(0.07))
                }
            }
            .onHover { hovering in
                withAnimation(KinMotion.easeOut(0.14)) {
                    isHovered = hovering
                }
            }
    }
}

extension View {
    func kinRowHover(cornerRadius: CGFloat = 12) -> some View {
        modifier(KinRowHoverModifier(cornerRadius: cornerRadius))
    }
}
