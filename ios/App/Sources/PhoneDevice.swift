import CommonCrypto
import CryptoKit
import ElmShared
import UIKit
import UniformTypeIdentifiers
import UserNotifications

/// Files the user chooses, sends or keeps.
final class PhoneDevice: NSObject, Device, UIDocumentPickerDelegate {
    /// The screen that dialogs open over.
    weak var screen: UIViewController?
    private var picked: ((String?) -> Void)?

    func pickText(done: @escaping (String?) -> Void) {
        guard let screen, picked == nil else { return done(nil) }
        picked = done
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.json, .plainText, .data])
        picker.delegate = self
        screen.present(picker, animated: true)
    }

    func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        guard let url = urls.first else { return finish(nil) }
        DispatchQueue.global(qos: .userInitiated).async {
            let allowed = url.startAccessingSecurityScopedResource()
            defer { if allowed { url.stopAccessingSecurityScopedResource() } }
            let text = Self.readBackup(url)
            // An unreadable file is answered like any other that is not a backup.
            DispatchQueue.main.async { self.finish(text ?? "") }
        }
    }

    /// Nil for a file larger than any backup; it is not read further than that.
    private static func readBackup(_ url: URL) -> String? {
        let most = Int(MainViewControllerKt.maxBackupBytes)
        guard let file = try? FileHandle(forReadingFrom: url) else { return nil }
        defer { try? file.close() }
        guard let data = try? file.read(upToCount: most + 1), data.count <= most else { return nil }
        return String(data: data, encoding: .utf8)
    }

    func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) { finish(nil) }

    private func finish(_ text: String?) {
        let done = picked
        picked = nil
        done?(text)
    }

    func shareText(name: String, text: String) {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        let file = folder.appendingPathComponent(name)
        do {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            try Data(text.utf8).write(to: file, options: .completeFileProtection)
        } catch {
            return
        }
        // It can hold logins, so the copy here goes as soon as it was sent or saved.
        share(file) { try? FileManager.default.removeItem(at: folder) }
    }

    func recordings() -> [RecordingFile] {
        let keys: [URLResourceKey] = [.fileSizeKey, .isRegularFileKey]
        let files = (try? FileManager.default.contentsOfDirectory(at: Recorder.finished, includingPropertiesForKeys: keys, options: .skipsHiddenFiles)) ?? []
        return files.compactMap { file in
            guard let values = try? file.resourceValues(forKeys: Set(keys)), values.isRegularFile == true else { return nil }
            return RecordingFile(name: file.lastPathComponent, bytes: Int64(values.fileSize ?? 0), url: file.absoluteString)
        }
    }

    func deleteRecording(name: String) {
        try? FileManager.default.removeItem(at: Recorder.finished.appendingPathComponent(name))
    }

    func shareRecording(name: String) { share(Recorder.finished.appendingPathComponent(name)) {} }

    func remind(id: Int64, title: String, text: String, at: Int64, done: @escaping (KotlinBoolean) -> Void) {
        let center = UNUserNotificationCenter.current()
        center.requestAuthorization(options: [.alert, .sound]) { allowed, _ in
            DispatchQueue.main.async {
                guard allowed else { return done(false) }
                let content = UNMutableNotificationContent()
                content.title = title
                content.body = text
                content.sound = .default
                let wait = max(1, Double(at) / 1000 - Date().timeIntervalSince1970)
                let trigger = UNTimeIntervalNotificationTrigger(timeInterval: wait, repeats: false)
                center.add(UNNotificationRequest(identifier: String(id), content: content, trigger: trigger)) { problem in
                    DispatchQueue.main.async { done(KotlinBoolean(bool: problem == nil)) }
                }
            }
        }
    }

    func forgetReminder(id: Int64) {
        let center = UNUserNotificationCenter.current()
        center.removePendingNotificationRequests(withIdentifiers: [String(id)])
        center.removeDeliveredNotifications(withIdentifiers: [String(id)])
    }

    func openApp(url: String, done: @escaping (KotlinBoolean) -> Void) {
        guard let address = URL(string: url) else { return done(false) }
        UIApplication.shared.open(address, options: [:]) { opened in done(KotlinBoolean(bool: opened)) }
    }

    private func share(_ file: URL, then done: @escaping () -> Void) {
        guard let screen else { return done() }
        let sheet = UIActivityViewController(activityItems: [file], applicationActivities: nil)
        sheet.completionWithItemsHandler = { _, _, _, _ in done() }
        // An iPad shows it as a bubble, which needs a place.
        sheet.popoverPresentationController?.sourceView = screen.view
        sheet.popoverPresentationController?.sourceRect = CGRect(x: screen.view.bounds.midX, y: screen.view.bounds.midY, width: 0, height: 0)
        sheet.popoverPresentationController?.permittedArrowDirections = []
        screen.present(sheet, animated: true)
    }
}

/// Encrypted backups, the same way as in the TV and computer versions.
final class PhoneCipher: BackupCipher {
    func encrypt(text: String, password: String, iterations: Int32) -> BackupCipherSealed? {
        var salt = Data(count: 16)
        guard salt.withUnsafeMutableBytes({ SecRandomCopyBytes(kSecRandomDefault, $0.count, $0.baseAddress!) }) == errSecSuccess,
              let key = deriveKey(password, salt, iterations),
              let box = try? AES.GCM.seal(Data(text.utf8), using: key)
        else { return nil }
        let iv = box.nonce.withUnsafeBytes { Data($0) }
        return BackupCipherSealed(salt: salt.base64EncodedString(), iv: iv.base64EncodedString(), data: (box.ciphertext + box.tag).base64EncodedString())
    }

    func decrypt(sealed: BackupCipherSealed, password: String, iterations: Int32) -> String? {
        let tagLength = 16
        guard let salt = Data(base64Encoded: sealed.salt), !salt.isEmpty,
              let iv = Data(base64Encoded: sealed.iv), let nonce = try? AES.GCM.Nonce(data: iv),
              let data = Data(base64Encoded: sealed.data), data.count > tagLength,
              let key = deriveKey(password, salt, iterations),
              let box = try? AES.GCM.SealedBox(nonce: nonce, ciphertext: data.dropLast(tagLength), tag: data.suffix(tagLength)),
              let plain = try? AES.GCM.open(box, using: key)
        else { return nil }
        return String(data: plain, encoding: .utf8)
    }

    private func deriveKey(_ password: String, _ salt: Data, _ iterations: Int32) -> SymmetricKey? {
        var key = [UInt8](repeating: 0, count: 32)
        let status = CCKeyDerivationPBKDF(
            CCPBKDFAlgorithm(kCCPBKDF2), password, password.utf8.count, [UInt8](salt), salt.count,
            CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA1), UInt32(iterations), &key, key.count)
        return status == kCCSuccess ? SymmetricKey(data: key) : nil
    }
}

/// VLC names its recordings itself, so each is written to a folder of its own and moved to Documents when it ends.
final class Recorder {
    static let finished = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
    private static let running = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        .appendingPathComponent("recording", isDirectory: true)

    /// What was being written when the app was closed.
    static func keepLeftovers() { contents(running).forEach { _ = keep($0) } }

    /// The last part of the path is the recording's name; the part before it makes two of the same second different.
    static func begin(_ name: String) -> URL? {
        let folder = running.appendingPathComponent(UUID().uuidString, isDirectory: true).appendingPathComponent(name, isDirectory: true)
        do {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            return folder
        } catch {
            return nil
        }
    }

    static func size(_ folder: URL) -> Int64 {
        contents(folder).reduce(0) { $0 + Int64(size(of: $1)) }
    }

    /// VLC needs a moment to close the file; `done` hears whether one with something in it was kept.
    static func finish(_ folder: URL, done: @escaping (Bool) -> Void) {
        // Also when the app is just going to the background.
        var task = UIBackgroundTaskIdentifier.invalid
        let end = {
            UIApplication.shared.endBackgroundTask(task)
            task = .invalid
        }
        task = UIApplication.shared.beginBackgroundTask(expirationHandler: end)
        func attempt(_ left: Int) {
            DispatchQueue.main.asyncAfter(deadline: .now() + 1) {
                if left > 0, size(folder) == 0 { return attempt(left - 1) }
                done(keep(folder.deletingLastPathComponent()))
                end()
            }
        }
        attempt(3)
    }

    /// Moves the recording in `place` (a folder made by `begin`) to Documents. What cannot be moved stays for the next start.
    private static func keep(_ place: URL) -> Bool {
        var kept = false
        var failed = false
        for folder in contents(place) {
            for file in contents(folder) where size(of: file) > 0 {
                var target = free(folder.lastPathComponent, file.pathExtension)
                do {
                    try FileManager.default.moveItem(at: file, to: target)
                    kept = true
                    // Large, and can be recorded again: not part of the phone's own backup.
                    var values = URLResourceValues()
                    values.isExcludedFromBackup = true
                    try? target.setResourceValues(values)
                } catch {
                    failed = true
                }
            }
        }
        if !failed { try? FileManager.default.removeItem(at: place) }
        return kept
    }

    /// A name that no recording has yet.
    private static func free(_ name: String, _ type: String) -> URL {
        var number = 1
        while true {
            let target = finished.appendingPathComponent(name + (number == 1 ? "" : " (\(number))")).appendingPathExtension(type)
            if !FileManager.default.fileExists(atPath: target.path) { return target }
            number += 1
        }
    }

    private static func size(of file: URL) -> Int { (try? file.resourceValues(forKeys: [.fileSizeKey]))?.fileSize ?? 0 }

    private static func contents(_ folder: URL) -> [URL] {
        (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: [.fileSizeKey])) ?? []
    }
}
