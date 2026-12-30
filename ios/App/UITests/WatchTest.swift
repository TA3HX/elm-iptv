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

    /// The player's buttons hide by themselves after 4 seconds: waits for that, then brings them back to have the full time.
    private func tapControl(_ label: String) {
        let gone = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: element("Close"))
        XCTAssertEqual(XCTWaiter.wait(for: [gone], timeout: 20), .completed, "The buttons did not hide")
        element("Video").tap()
        tap(label, wait: 3)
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
            tapControl("Close")
        }

        tap("Test TS")
        XCTAssertTrue(element("Pause").waitForExistence(timeout: 40))
        tapControl("Full screen")
        sleep(3)
        XCTAssertGreaterThan(app.frame.width, app.frame.height)
        picture("5 full screen")
        tapControl("Close")
        // Back in the category that was open, not at the start.
        XCTAssertTrue(element("Test HLS").waitForExistence(timeout: 10))

        // The list is still there after a restart.
        app.terminate()
        app.launch()
        XCTAssertTrue(element("Recently watched").waitForExistence(timeout: 20))
        picture("6 after a restart")
    }
}
