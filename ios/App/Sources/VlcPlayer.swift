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
    private var buffer: Int32 = 1500
    /// The players that keep the display on, because they show something.
    private static var showing = Set<ObjectIdentifier>()
    /// Where the running recording is written.
    private var recording: URL?

    var onEvent: ((String) -> Void)?
    var onRecorded: ((KotlinBoolean) -> Void)?
    /// Counts the streams, so a late answer about one is not taken for the next.
    private var opened = 0
    var view: UIView { container }

    override init() {
        super.init()
        container.onLayout = { [weak self] in self?.applyFill() }
    }

    func open(url: String, userAgent: String, startMs: Int64) {
        dropPlayer()
        guard let address = URL(string: url) else {
            // After open() has returned, like every other message.
            let current = opened
            DispatchQueue.main.async { [weak self] in
                guard let self, self.opened == current else { return }
                self.onEvent?("failed")
            }
            return
        }
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        try? AVAudioSession.sharedInstance().setActive(true)

        let media = VLCMedia(url: address)
        media.addOption(":http-user-agent=\(userAgent)")
        media.addOption(":network-caching=\(buffer)")
        if address.scheme?.lowercased() == "rtsp" { media.addOption(":rtsp-tcp") }
        if startMs > 0 { media.addOption(":start-time=\(Double(startMs) / 1000)") }

        let player = VLCMediaPlayer()
        player.drawable = container.newSurface()
        player.delegate = self
        player.media = media
        self.player = player
        show(true)
        player.play()
    }

    func close() {
        dropPlayer()
        show(false)
    }

    private func show(_ on: Bool) {
        if on { Self.showing.insert(ObjectIdentifier(self)) } else { Self.showing.remove(ObjectIdentifier(self)) }
        UIApplication.shared.isIdleTimerDisabled = !Self.showing.isEmpty
    }

    func setPaused(paused: Bool) {
        if paused { player?.pause() } else { player?.play() }
        show(!paused)
    }

    func position() -> Int64 { started ? player?.time.value?.int64Value ?? 0 : 0 }
    func duration() -> Int64 { player?.media?.length.value?.int64Value ?? 0 }

    func seek(ms: Int64) {
        guard let player, player.isSeekable else { return }
        player.time = VLCTime(number: NSNumber(value: ms))
    }

    func startRecording(name: String) -> Bool {
        finishRecording()
        guard let player, let folder = Recorder.begin(name) else { return false }
        recording = folder
        // True means it was refused in some versions of VLCKit and accepted in others; the file itself tells
        // (recordedBytes and onRecorded).
        _ = player.startRecording(atPath: folder.path)
        return true
    }

    func stopRecording() {
        player?.stopRecording()
        finishRecording()
    }

    func recordedBytes() -> Int64 { recording.map(Recorder.size) ?? 0 }

    private func finishRecording() {
        guard let folder = recording else { return }
        recording = nil
        Recorder.finish(folder) { [weak self] kept in self?.onRecorded?(KotlinBoolean(bool: kept)) }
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

    func setRate(rate: Float) { player?.rate = rate }
    /// VLC counts in microseconds.
    func setAudioDelay(ms: Int32) { player?.currentAudioPlaybackDelay = Int(ms) * 1000 }
    func setMuted(muted: Bool) { player?.audio?.isMuted = muted }
    func setBuffer(ms: Int32) { buffer = ms }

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
        opened += 1
        player?.delegate = nil
        player?.stop()
        player = nil
        finishRecording()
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
