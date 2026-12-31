import UIKit

enum OrientationLock {
    static var mask: UIInterfaceOrientationMask = .allButUpsideDown

    static func set(_ mask: UIInterfaceOrientationMask, landscapePreferred: Bool = false) {
        Self.mask = mask
        #if targetEnvironment(macCatalyst)
        // Mac windows are freely resizable — never force a rotation.
        return
        #else
        guard let scene = UIApplication.shared.connectedScenes
            .compactMap({ $0 as? UIWindowScene })
            .first
        else { return }

        let preferences = UIWindowScene.GeometryPreferences.iOS(interfaceOrientations: mask)
        scene.requestGeometryUpdate(preferences) { _ in }

        if landscapePreferred {
            let value = UIInterfaceOrientation.landscapeRight.rawValue
            UIDevice.current.setValue(value, forKey: "orientation")
        } else if mask.contains(.portrait) {
            let value = UIInterfaceOrientation.portrait.rawValue
            UIDevice.current.setValue(value, forKey: "orientation")
        }
        UIViewController.attemptRotationToDeviceOrientation()
        #endif
    }

    static func lockLandscape() {
        set([.landscapeLeft, .landscapeRight], landscapePreferred: true)
    }

    static func unlockAll() {
        // Allow any orientation but do not force a rotate — forcing portrait here
        // is what flashed the UI when remounting the player between episodes.
        mask = .allButUpsideDown
        guard let scene = UIApplication.shared.connectedScenes
            .compactMap({ $0 as? UIWindowScene })
            .first
        else { return }
        let preferences = UIWindowScene.GeometryPreferences.iOS(interfaceOrientations: mask)
        scene.requestGeometryUpdate(preferences) { _ in }
        UIViewController.attemptRotationToDeviceOrientation()
    }
}

final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(
        _ application: UIApplication,
        supportedInterfaceOrientationsFor window: UIWindow?
    ) -> UIInterfaceOrientationMask {
        OrientationLock.mask
    }
}
