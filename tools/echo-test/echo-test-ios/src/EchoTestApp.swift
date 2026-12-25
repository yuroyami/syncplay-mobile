import KotlinModules
import SwiftUI

struct EchoTestView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> some UIViewController {
        ViewControllerKt.ViewController()
    }
    func updateUIViewController(_ uiViewController: UIViewControllerType, context: Context) {}
}

@main
struct EchoTestApp: App {
    var body: some Scene {
        WindowGroup {
            EchoTestView().ignoresSafeArea()
        }
    }
}
