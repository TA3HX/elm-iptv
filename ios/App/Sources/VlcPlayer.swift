import AVFoundation
import ElmShared
import MobileVLCKit
import UIKit

/// Plays streams with VLC. Every stream gets its own VLC player, so late messages of the one before are never
/// taken for the new one.
final class VlcPlayer: NSObject, NativePlayer, VLCMediaPlayerDelegate {
    private let container = VideoView()
    private var player: VLCMediaPlayer?
    private var started = false
    private var fill = false

    var onEvent: ((String) -> Void)?
    var view: UIView { container }

    override init() {
        super.init()
        container.onLayout = { [weak self] in self?.applyFill() }
    }

    func open(url: String, userAgent: String) {
        dropPlayer()
        guard let address = URL(string: url) else {
            // After open() has returned, like every other message.
            DispatchQueue.main.async { [weak self] in self?.onEvent?("failed") }
            return
        }
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        try? AVAudioSession.sharedInstance().setActive(true)

        let media = VLCMedia(url: address)
        media.addOption(":http-user-agent=\(userAgent)")
        media.addOption(":network-caching=1500")
        if address.scheme?.lowercased() == "rtsp" { media.addOption(":rtsp-tcp") }

        let player = VLCMediaPlayer()
        player.drawable = container.newSurface()
        player.delegate = self
        player.media = media
        self.player = player
        UIApplication.shared.isIdleTimerDisabled = true
        player.play()
    }

    func close() {
        dropPlayer()
        UIApplication.shared.isIdleTimerDisabled = false
    }

    func setPaused(paused: Bool) {
        if paused { player?.pause() } else { player?.play() }
        UIApplication.shared.isIdleTimerDisabled = !paused
    }

    func audioTracks() -> [Track] {
        tracks(player?.audioTrackNames, player?.audioTrackIndexes, player?.currentAudioTrackIndex)
    }

    func subtitleTracks() -> [Track] {
        tracks(player?.videoSubTitlesNames, player?.videoSubTitlesIndexes, player?.currentVideoSubTitleIndex)
    }

    func selectAudio(id: Int32) { player?.currentAudioTrackIndex = id }
    func selectSubtitle(id: Int32) { player?.currentVideoSubTitleIndex = id }

    func setFill(fill: Bool) {
        self.fill = fill
        applyFill()
    }

    private func tracks(_ names: [Any]?, _ ids: [Any]?, _ current: Int32?) -> [Track] {
        zip(names ?? [], ids ?? []).compactMap { name, id in
            guard let name = name as? String, let id = id as? NSNumber else { return nil }
            return Track(id: id.int32Value, name: name, selected: id.int32Value == current)
        }
    }

    /// Fills the view by cutting the picture's edges; nil shows the whole picture.
    private func applyFill() {
        guard let player else { return }
        let size = container.bounds.size
        if fill, size.width > 0, size.height > 0 {
            let shape = "\(Int(size.width)):\(Int(size.height))"
            shape.withCString { player.videoCropGeometry = UnsafeMutablePointer(mutating: $0) }
        } else {
            player.videoCropGeometry = nil
        }
    }

    private func dropPlayer() {
        player?.delegate = nil
        player?.stop()
        player = nil
        started = false
    }

    // VLC calls these on the main thread or its own, depending on the version.

    func mediaPlayerTimeChanged(_ notification: Notification) {
        report(notification) { owner in
            // The first moving second is the first picture; "playing" alone comes before it.
            guard !owner.started else { return nil }
            owner.started = true
            owner.applyFill()
            return "playing"
        }
    }

    func mediaPlayerStateChanged(_ notification: Notification) {
        report(notification) { owner in
            switch owner.player?.state {
            case .error: return "failed"
            case .ended, .stopped: return "ended"
            default: return nil
            }
        }
    }

    private func report(_ notification: Notification, _ event: @escaping (VlcPlayer) -> String?) {
        let sender = notification.object as? VLCMediaPlayer
        DispatchQueue.main.async { [weak self] in
            guard let self, let player = self.player, sender === player, let name = event(self) else { return }
            self.onEvent?(name)
        }
    }
}

/// The black area VLC draws in; the newest stream's surface is on top.
private final class VideoView: UIView {
    var onLayout: (() -> Void)?
    private var surface: UIView?

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .black
        clipsToBounds = true
        isUserInteractionEnabled = false
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError("not used") }

    func newSurface() -> UIView {
        surface?.removeFromSuperview()
        let next = UIView(frame: bounds)
        next.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        addSubview(next)
        surface = next
        return next
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        onLayout?()
    }
}
