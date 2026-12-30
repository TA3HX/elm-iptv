import ElmShared
import UIKit
import UserNotifications

@main
final class AppDelegate: UIResponder, UIApplicationDelegate {
    func application(
        _ application: UIApplication,
        configurationForConnecting session: UISceneSession,
        options: UIScene.ConnectionOptions
    ) -> UISceneConfiguration {
        let configuration = UISceneConfiguration(name: nil, sessionRole: session.role)
        configuration.delegateClass = SceneDelegate.self
        return configuration
    }
}

final class SceneDelegate: UIResponder, UIWindowSceneDelegate, UNUserNotificationCenterDelegate {
    var window: UIWindow?
    private let device = PhoneDevice()
    private lazy var app: ElmApp = {
        Recorder.keepLeftovers()
        return ElmApp(player: VlcPlayer(), newPlayer: { VlcPlayer() }, device: device, cipher: PhoneCipher())
    }()

    func scene(_ scene: UIScene, willConnectTo session: UISceneSession, options: UIScene.ConnectionOptions) {
        guard let scene = scene as? UIWindowScene else { return }
        let window = UIWindow(windowScene: scene)
        window.overrideUserInterfaceStyle = .dark
        let root = RootViewController(app: app)
        device.screen = root
        window.rootViewController = root
        window.makeKeyAndVisible()
        self.window = window
        UNUserNotificationCenter.current().delegate = self
        // Opened by touching a reminder.
        if let answer = options.notificationResponse { open(answer) }
    }

    /// A reminder is also shown while the app is open.
    func userNotificationCenter(
        _ center: UNUserNotificationCenter, willPresent notification: UNNotification,
        withCompletionHandler done: @escaping (UNNotificationPresentationOptions) -> Void
    ) { done([.banner, .sound]) }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter, didReceive answer: UNNotificationResponse,
        withCompletionHandler done: @escaping () -> Void
    ) {
        open(answer)
        done()
    }

    private func open(_ answer: UNNotificationResponse) {
        if let id = Int64(answer.notification.request.identifier) { app.openReminder(id: id) }
    }

    func sceneDidEnterBackground(_ scene: UIScene) { app.background() }
    func sceneWillEnterForeground(_ scene: UIScene) { app.foreground() }
}

/// Holds the shared screens and turns the display for the full-screen button.
final class RootViewController: UIViewController {
    private let app: ElmApp
    /// Kept to one direction after the button, until the phone itself is held that way.
    private var allowed: UIInterfaceOrientationMask = .all

    init(app: ElmApp) {
        self.app = app
        super.init(nibName: nil, bundle: nil)
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError("not used") }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = UIColor(named: "LaunchBackground")
        let content = app.viewController { [weak self] landscape in
            self?.rotate(landscape: landscape.boolValue)
        }
        addChild(content)
        content.view.frame = view.bounds
        content.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        view.addSubview(content.view)
        content.didMove(toParent: self)
        UIDevice.current.beginGeneratingDeviceOrientationNotifications()
        NotificationCenter.default.addObserver(
            self, selector: #selector(phoneTurned), name: UIDevice.orientationDidChangeNotification, object: nil)
    }

    override var supportedInterfaceOrientations: UIInterfaceOrientationMask { allowed }
    override var prefersStatusBarHidden: Bool { traitCollection.verticalSizeClass == .compact }
    override var prefersHomeIndicatorAutoHidden: Bool { traitCollection.verticalSizeClass == .compact }

    override func traitCollectionDidChange(_ previous: UITraitCollection?) {
        super.traitCollectionDidChange(previous)
        setNeedsStatusBarAppearanceUpdate()
        setNeedsUpdateOfHomeIndicatorAutoHidden()
    }

    private func rotate(landscape: Bool) {
        allowed = landscape ? .landscape : .portrait
        setNeedsUpdateOfSupportedInterfaceOrientations()
        view.window?.windowScene?.requestGeometryUpdate(.iOS(interfaceOrientations: allowed))
    }

    @objc private func phoneTurned() {
        let phone = UIDevice.current.orientation
        guard (allowed == .landscape && phone.isLandscape) || (allowed == .portrait && phone == .portrait) else { return }
        allowed = .all
        setNeedsUpdateOfSupportedInterfaceOrientations()
    }
}
