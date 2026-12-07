import SwiftUI
import UIKit

/// 5.21.0: live skin in the player profile – current Java or Bedrock skin (front view), refreshed while the profile is open.
/// Falls back to the normal avatar when the suite is older or no skin is known.
struct SuiteLiveSkinView: View {
    let suite: SuiteAPI
    let player: String
    let row: JSON
    let platform: PlayerPlatform
    var height: CGFloat = 96
    @State private var image: UIImage?
    @State private var texture = ""

    private var uuid: String? {
        if UUID(uuidString: player) != nil { return player }
        let id = row["id"].string.isEmpty ? row["uuid"].string : row["id"].string
        return UUID(uuidString: id) != nil ? id : nil
    }

    var body: some View {
        Group {
            if let image {
                Image(uiImage: image).resizable().interpolation(.none).aspectRatio(0.5, contentMode: .fit).frame(height: height)
                    .shadow(color: .black.opacity(0.35), radius: 6, y: 3)
                    .accessibilityLabel("Aktueller Skin")
                    .transition(.opacity)
            } else {
                SuitePlayerAvatar(row: row, size: 56, platformOverride: platform)
            }
        }
        .task(id: player) { await refreshLoop() }
    }

    private func refreshLoop() async {
        guard suite.features.contains("player-skin-v1"), suite.can("data.profile"), !suite.demo, let uuid else { return }
        while !Task.isCancelled {
            await load(uuid)
            // Skins change rarely; online players are checked again every 30 seconds.
            do { try await Task.sleep(for: .seconds(30)) } catch { return }
        }
    }

    private func load(_ uuid: String) async {
        do {
            let info = try await suite.request("player-skin", query: ["player": uuid])
            let id = info["texture"].string
            guard !id.isEmpty, id != texture else { return }
            let data = try await suite.raw("player-skin/image", query: ["player": uuid])
            guard let skin = UIImage(data: data)?.cgImage, let front = Self.front(skin, slim: info["slim"].bool) else { return }
            texture = id
            withAnimation(.easeInOut(duration: 0.25)) { image = front }
        } catch { }
    }

    /// Composes the 16×32 front view (scaled for HD skins) with nearest-neighbour sampling.
    static func front(_ skin: CGImage, slim: Bool) -> UIImage? {
        guard SuiteSkinLayout.valid(width: skin.width, height: skin.height) else { return nil }
        let scale = skin.width / 64
        let size = CGSize(width: SuiteSkinLayout.canvas.width * scale, height: SuiteSkinLayout.canvas.height * scale)
        let format = UIGraphicsImageRendererFormat(); format.scale = 1; format.opaque = false
        return UIGraphicsImageRenderer(size: size, format: format).image { ctx in
            let g = ctx.cgContext
            g.interpolationQuality = .none
            for part in SuiteSkinLayout.front(height: skin.height / scale, slim: slim) {
                let s = part.source
                guard let piece = skin.cropping(to: CGRect(x: s.x * scale, y: s.y * scale, width: s.w * scale, height: s.h * scale)) else { continue }
                let rect = CGRect(x: part.target.x * scale, y: part.target.y * scale, width: s.w * scale, height: s.h * scale)
                g.saveGState()
                // UIKit context is flipped relative to CGImage drawing.
                g.translateBy(x: part.mirrored ? rect.maxX : rect.minX, y: rect.maxY)
                g.scaleBy(x: part.mirrored ? -1 : 1, y: -1)
                g.draw(piece, in: CGRect(x: 0, y: 0, width: rect.width, height: rect.height))
                g.restoreGState()
            }
        }
    }
}
