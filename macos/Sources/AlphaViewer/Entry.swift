import AppKit

@MainActor
public enum AlphaViewerEntry {
    public static func run() {
        let app = NSApplication.shared
        let delegate = AppDelegate()
        app.delegate = delegate
        app.setActivationPolicy(.regular)
        withExtendedLifetime(delegate) { app.run() }
    }

    /// A separate UI process isolates shortcut capture from the sharing panel.
    /// Both modes use the same signed binary, identity and bundled resources.
    public static func launch(url: URL? = nil) -> Bool {
        guard let executable = Bundle.main.executableURL else { return false }
        var arguments = ["--viewer"]
        if let url {
            guard let address = ViewerController.normalize(url.absoluteString) else { return false }
            arguments.append(address.absoluteString)
        }
        let task = Process()
        task.executableURL = executable
        task.arguments = arguments
        task.standardInput = FileHandle.nullDevice
        task.standardOutput = FileHandle.nullDevice
        task.standardError = FileHandle.nullDevice
        do { try task.run(); return true } catch { return false }
    }
}
