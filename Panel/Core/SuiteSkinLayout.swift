import Foundation

/// 5.21.0: front view of a Minecraft skin (Java and Bedrock via Geyser) in a 16×32 pixel canvas.
/// Pure geometry so it can be unit-tested; the view crops and draws these parts with nearest-neighbour scaling.
enum SuiteSkinLayout {
    struct Part: Equatable {
        let source: (x: Int, y: Int, w: Int, h: Int)
        let target: (x: Int, y: Int)
        let mirrored: Bool
        let overlay: Bool
        static func == (a: Part, b: Part) -> Bool {
            a.source == b.source && a.target == b.target && a.mirrored == b.mirrored && a.overlay == b.overlay
        }
    }

    static let canvas = (width: 16, height: 32)

    /// - Parameters:
    ///   - height: 64 for modern skins, 32 for legacy skins (left limbs mirror the right ones, no overlays except the hat).
    ///   - slim: Alex model with 3-pixel arms.
    static func front(height: Int, slim: Bool) -> [Part] {
        let arm = slim ? 3 : 4
        let modern = height >= 64
        var parts: [Part] = [
            Part(source: (8, 8, 8, 8), target: (4, 0), mirrored: false, overlay: false),       // head
            Part(source: (20, 20, 8, 12), target: (4, 8), mirrored: false, overlay: false),    // body
            Part(source: (44, 20, arm, 12), target: (4 - arm, 8), mirrored: false, overlay: false), // right arm (viewer's left)
            Part(source: (4, 20, 4, 12), target: (4, 20), mirrored: false, overlay: false)     // right leg
        ]
        if modern {
            parts.append(Part(source: (36, 52, arm, 12), target: (12, 8), mirrored: false, overlay: false)) // left arm
            parts.append(Part(source: (20, 52, 4, 12), target: (8, 20), mirrored: false, overlay: false))   // left leg
        } else {
            parts.append(Part(source: (44, 20, arm, 12), target: (12, 8), mirrored: true, overlay: false))
            parts.append(Part(source: (4, 20, 4, 12), target: (8, 20), mirrored: true, overlay: false))
        }
        parts.append(Part(source: (40, 8, 8, 8), target: (4, 0), mirrored: false, overlay: true))          // hat
        if modern {
            parts.append(Part(source: (20, 36, 8, 12), target: (4, 8), mirrored: false, overlay: true))    // jacket
            parts.append(Part(source: (44, 36, arm, 12), target: (4 - arm, 8), mirrored: false, overlay: true))
            parts.append(Part(source: (52, 52, arm, 12), target: (12, 8), mirrored: false, overlay: true))
            parts.append(Part(source: (4, 36, 4, 12), target: (4, 20), mirrored: false, overlay: true))
            parts.append(Part(source: (4, 52, 4, 12), target: (8, 20), mirrored: false, overlay: true))
        }
        return parts
    }

    /// Only well-formed skins are drawn (64×64 or legacy 64×32, also HD multiples).
    static func valid(width: Int, height: Int) -> Bool {
        width >= 64 && width % 64 == 0 && (height == width || height * 2 == width)
    }
}
