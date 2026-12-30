import XCTest

/// Adds a playlist from the test server on this Mac, opens channels and keeps pictures of what is seen.
final class WatchTest: XCTestCase {
    private let app = XCUIApplication()

    override func setUp() {
        continueAfterFailure = false
        app.launchArguments = ["-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
    }

    private func element(_ label: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label == %@ OR label BEGINSWITH %@", label, label)).firstMatch
    }

    private func tap(_ label: String, wait: TimeInterval = 15) {
        let e = element(label)
        if !e.waitForExistence(timeout: wait) {
            picture("missing \(label)")
            print(app.debugDescription)
            XCTFail("Not on the screen: \(label)")
        }
        e.tap()
    }

    /// The player's buttons hide by themselves after 4 seconds, which a busy Mac can need for one touch: brings them
    /// back and touches again until `done` is seen.
    private func tapControl(_ label: String, until done: () -> Bool) {
        for _ in 1...6 {
            if !element(label).exists { element("Video").tap() }
            // A snapshot can be missing without failing the test, unlike tap().
            if let frame = try? element(label).snapshot().frame {
                app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: frame.midX, dy: frame.midY)).tap()
            }
            for _ in 1...3 {
                sleep(1)
                if done() { return }
            }
        }
        picture("no answer from \(label)")
        print(app.debugDescription)
        XCTFail("\(label) did nothing")
    }

    private func closePlayer() {
        tapControl("Close") { !element("Video").exists }
    }

    private func picture(_ name: String) {
        let shot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }

    func testAddAPlaylistAndWatch() {
        app.launch()
        XCTAssertTrue(element("ELM IPTV").waitForExistence(timeout: 30))
        picture("1 welcome")
        tap("M3U address")
        tap("Playlist address")
        app.typeText("http://localhost:8099/list.m3u")
        picture("2 address")
        app.typeText("\n")
        tap("Add the playlist")
        tap("All channels", wait: 30)
        picture("3 channels")

        for channel in ["Test TS", "Test HLS"] {
            tap(channel)
            // "Pause" is only there while VLC really plays.
            let playing = element("Pause").waitForExistence(timeout: 40)
            sleep(2)
            picture("4 \(channel)")
            if !playing { print(app.debugDescription) }
            XCTAssertTrue(playing, "\(channel) did not play")
            closePlayer()
        }

        tap("Test TS")
        XCTAssertTrue(element("Pause").waitForExistence(timeout: 40))
        tapControl("Full screen") { app.frame.width > app.frame.height }
        sleep(3)
        XCTAssertGreaterThan(app.frame.width, app.frame.height)
        picture("5 full screen")
        // The phone is turned too: touches are sent by the way the phone is held, not by the way the app is drawn.
        XCUIDevice.shared.orientation = .landscapeLeft
        sleep(2)
        XCTAssertGreaterThan(app.frame.width, app.frame.height)
        closePlayer()
        // Back in the category that was open, not at the start.
        let back = element("Test HLS").waitForExistence(timeout: 10)
        sleep(1)
        picture("6 closed")
        if !back { print(app.debugDescription) }
        XCTAssertTrue(back, "The channel did not close")
        XCTAssertFalse(element("Video").exists)
        XCTAssertGreaterThan(app.frame.height, app.frame.width)
        XCUIDevice.shared.orientation = .portrait

        // The list is still there after a restart.
        app.terminate()
        app.launch()
        XCTAssertTrue(element("Recently watched").waitForExistence(timeout: 20))
        picture("7 after a restart")

        // Two channels side by side, from the menu of a long touch.
        tap("All channels")
        XCTAssertTrue(element("Test TS").waitForExistence(timeout: 10))
        element("Test TS").press(forDuration: 1.2)
        picture("8 channel menu")
        tap("Watch side by side")
        tap("Add a channel")
        tap("Test HLS")
        sleep(8)
        picture("9 side by side")
        XCTAssertEqual(app.buttons.matching(NSPredicate(format: "label == %@", "Close this window")).count, 2)
        XCTAssertEqual(app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", "Did not open")).count, 0)
        tap("Close")
        tap("Settings")
        XCTAssertTrue(element("Profiles and PIN").waitForExistence(timeout: 10))
        picture("10 settings")
    }
}
