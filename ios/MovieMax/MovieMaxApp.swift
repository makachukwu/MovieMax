import SwiftUI

@main
struct MovieMaxApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate
    @StateObject private var appState = AppState()

    init() {
        DeviceIdentity.clearLegacyCredentials()
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(appState)
                .preferredColorScheme(.dark)
                #if targetEnvironment(macCatalyst)
                .frame(minWidth: 960, minHeight: 640)
                #endif
        }
    }
}
