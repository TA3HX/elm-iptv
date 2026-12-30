import CommonCrypto
import CryptoKit
import ElmShared
import UIKit
import UniformTypeIdentifiers

/// Files the user chooses, sends or keeps.
final class PhoneDevice: NSObject, Device, UIDocumentPickerDelegate {
    /// The screen that dialogs open over.
    weak var screen: UIViewController?
    private var picked: ((String?) -> Void)?

    /// Backups are small; anything far larger is not one.
    private static let maxBackupBytes = 20_000_000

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
            let size = (try? url.resourceValues(forKeys: [.fileSizeKey]))?.fileSize ?? 0
            let text = size <= Self.maxBackupBytes ? try? String(contentsOf: url, encoding: .utf8) : nil
            // An unreadable file is answered like any other that is not a backup.
            DispatchQueue.main.async { self.finish(text ?? "") }
        }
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
    static func keepLeftovers() {
        let folders = (try? FileManager.default.contentsOfDirectory(at: running, includingPropertiesForKeys: nil)) ?? []
        folders.forEach(finish)
    }

    /// The folder's name is the recording's.
    static func begin(_ name: String) -> URL? {
        let folder = running.appendingPathComponent(name, isDirectory: true)
        do {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            return folder
        } catch {
            return nil
        }
    }

    static func finish(_ folder: URL) {
        let files = (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? []
        var moved = true
        for (i, file) in files.enumerated() {
            let name = folder.lastPathComponent + (i == 0 ? "" : " (\(i + 1))")
            var target = finished.appendingPathComponent(name).appendingPathExtension(file.pathExtension)
            do {
                try FileManager.default.moveItem(at: file, to: target)
                // Large, and can be recorded again: not part of the phone's own backup.
                var values = URLResourceValues()
                values.isExcludedFromBackup = true
                try? target.setResourceValues(values)
            } catch {
                moved = false
            }
        }
        if moved { try? FileManager.default.removeItem(at: folder) }
    }
}
