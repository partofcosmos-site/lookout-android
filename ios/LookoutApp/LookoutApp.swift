import SwiftUI

@main
struct LookoutApp: App {
    @StateObject private var store = LookoutStore()

    var body: some Scene {
        WindowGroup {
            RootTabView()
                .environmentObject(store)
                .preferredColorScheme(.dark)
                .tint(CalmPalette.crimson)
                .onOpenURL { url in
                    let extracted = LookoutUploader.extractToken(from: url.absoluteString)
                    if !extracted.isEmpty {
                        store.updateToken(extracted)
                    }
                }
        }
    }
}
