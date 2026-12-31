import AppKit
import HeadroomKit
import SwiftUI
@testable import HeadroomApp

/// Draws the panel off screen, so its states can be looked at without opening the app.
@MainActor
enum StateRenderer {
    static func png(_ scene: Fixtures.Scene, dark: Bool, wallpaper: Bool = true) async -> Data? {
        let state = PanelState(model: scene.model)
        state.isShown = true
        scene.configure(state)
        let permission = await allowed()
        return await png(size: CGSize(width: 420, height: 900), dark: dark) {
            PanelRoot()
                .environment(state)
                .environment(scene.model)
                .environment(permission)
                .padding(.top, 20)
                .background { if wallpaper { Wallpaper(dark: dark) } }
        }
    }

    /// macOS lets Headroom notify, so the bells show what the accounts say.
    static func allowed() async -> NotificationPermission {
        let permission = NotificationPermission(NotificationAccess(status: { .authorized }, request: {}, openSettings: {}))
        await permission.update()
        return permission
    }

    static func png(size: CGSize, dark: Bool, @ViewBuilder _ content: () -> some View) async -> Data? {
        let window = NSWindow(contentRect: CGRect(origin: CGPoint(x: -4000, y: -4000), size: size), styleMask: .borderless, backing: .buffered, defer: false)
        window.isReleasedWhenClosed = false
        window.appearance = NSAppearance(named: dark ? .darkAqua : .aqua)
        let host = NSHostingView(rootView: content().environment(\.isRendering, true))
        host.sizingOptions = []
        host.frame = CGRect(origin: .zero, size: size)
        window.contentView = host
        window.orderFrontRegardless()
        defer { window.close() }
        // Two turns of the run loop: one to lay out, one for what the layout changed.
        try? await Task.sleep(for: .milliseconds(120))
        host.layoutSubtreeIfNeeded()
        guard let bitmap = host.bitmapImageRepForCachingDisplay(in: host.bounds) else { return nil }
        host.cacheDisplay(in: host.bounds, to: bitmap)
        return bitmap.representation(using: .png, properties: [:])
    }
}

private struct Wallpaper: View {
    let dark: Bool

    var body: some View {
        LinearGradient(colors: dark ? [.indigo.opacity(0.7), .black] : [.cyan.opacity(0.5), .orange.opacity(0.35)],
                       startPoint: .topLeading, endPoint: .bottomTrailing)
    }
}

/// The menu bar item in every style, on a light and a dark menu bar, as big as it is and enlarged.
struct StatusSheet: View {
    private let contents: [StatusContent] = [
        .mark,
        .skyline([Column(level: 0.38), Column(level: 0.79), Column(level: 0.26), Column(level: 0.09, isInTrouble: true)]),
        .skyline([Column(level: 1), Column(level: 0), Column(level: 0.5, stale: true)]),
        .skyline([Column(level: 0.6)]),
        .account(Fixtures.provider("claude"), text: "38%"),
        .account(Fixtures.provider("grok"), text: "20h"),
        .account(Fixtures.provider("claude"), text: "–"),
    ]

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            ForEach([1.0, 4.0], id: \.self) { scale in
                ForEach([false, true], id: \.self) { dark in
                    HStack(spacing: 14 * scale) {
                        ForEach(Array(contents.enumerated()), id: \.offset) { _, content in
                            HStack(spacing: 3 * scale) {
                                let image = StatusImage.image(for: content)
                                Image(nsImage: image).resizable().renderingMode(.template)
                                    .frame(width: image.size.width * scale, height: 18 * scale)
                                if case let .account(_, text) = content {
                                    Text(text).font(.system(size: 12 * scale, weight: .medium).monospacedDigit())
                                }
                            }
                        }
                    }
                    .foregroundStyle(dark ? .white : .black)
                    .padding(.horizontal, 12).padding(.vertical, 3 * scale)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(dark ? Color(white: 0.16) : Color(white: 0.9))
                }
            }
        }
    }
}

/// The windows' contents, step by step.
@MainActor
enum WindowScenes {
    struct Scene {
        let name: String
        let size: CGSize
        let view: AnyView
    }

    static func all() async -> [Scene] {
        let permission = await StateRenderer.allowed()
        func framed(_ view: some View, _ model: AppModel) -> AnyView { Self.framed(view, model, permission) }
        let signIn = CGSize(width: ProviderPicker.width, height: SignInWindow.height(of: Fixtures.model(Fixtures.typical())))
        let steps: [(String, any SignInUi)] = [
            ("picker", SignInUiIdle.shared),
            ("browser", SignInUiBrowser(providerId: "claude", providerName: "Claude", authorizationUrl: "https://example.com/authorize", codeRejected: false)),
            ("device", SignInUiDeviceCode(providerId: "copilot", providerName: "GitHub Copilot", userCode: "ABCD-1234", verificationUrl: "https://github.com/login/device")),
            ("key", SignInUiApiKey(providerId: "zai", providerName: "Z.AI", keyRejected: true, rejection: "unauthorized")),
            ("finishing", SignInUiFinishing(providerId: "claude", providerName: "Claude")),
            ("success", SignInUiSuccess(providerId: "claude", providerName: "Claude", accountLabel: "ada@example.com")),
            ("failed", SignInUiFailed(providerId: "claude", providerName: "Claude", error: "network")),
        ]
        var scenes = steps.map { name, step in
            let model = Fixtures.model(Fixtures.typical())
            model.signInStep = step
            return Scene(name: "signin-\(name)", size: signIn, view: framed(SignInView(mode: .add, height: signIn.height) {}, model))
        }
        let hubSteps: [(String, any SignInUi)] = [
            ("picker", SignInUiIdle.shared),
            ("key", SignInUiApiKey(providerId: "zai", providerName: "Z.AI", keyRejected: false, rejection: nil)),
            ("same", SignInUiSameAccount(providerId: "copilot", providerName: "GitHub Copilot", accounts: [
                SignInUiKnownAccount(id: "a", name: "Work"), SignInUiKnownAccount(id: "b", name: "a-very-long-name-for-an-account@example.com"),
            ])),
            ("same-many", SignInUiSameAccount(providerId: "zai", providerName: "Z.AI", accounts: (1...6).map {
                SignInUiKnownAccount(id: "\($0)", name: "Z.AI \($0)")
            })),
            ("failed", SignInUiFailed(providerId: "claude", providerName: "Claude", error: "hubNetwork")),
        ]
        scenes += hubSteps.map { name, step in
            let model = Fixtures.onHub(Fixtures.typical())
            model.signInStep = step
            return Scene(name: "hub-signin-\(name)", size: signIn, view: framed(SignInView(mode: .add, height: signIn.height) {}, model))
        }
        let cursor: [(String, any ServiceSignInUi)] = [
            ("waiting", ServiceSignInUiWaiting(url: "https://example.com", opened: 1)), ("done", ServiceSignInUiDone.shared),
            ("failed", ServiceSignInUiFailed(error: "network")),
        ]
        scenes += cursor.map { name, step in
            Scene(name: "cursor-\(name)", size: signIn, view: framed(SignInView(mode: .add, height: signIn.height) {}, Fixtures.connectingCursor(step)))
        }
        let hubCursor = Fixtures.onHub([Fixtures.grok(cursor: "notLinked")])
        scenes.append(Scene(name: "hub-signin-picker-cursor", size: signIn, view: framed(SignInView(mode: .add, height: signIn.height) {}, hubCursor)))
        let model = Fixtures.model(Fixtures.typical())
        scenes.append(Scene(name: "settings-notifications", size: CGSize(width: 500, height: 520), view: framed(NotificationSettings(), model)))
        scenes.append(Scene(name: "settings-menubar", size: CGSize(width: 500, height: 390), view: framed(MenuBarSettings(), model)))
        let picked = UserDefaults(suiteName: "headroom-pictures-account")
        picked?.set(StatusStyle.account.rawValue, forKey: StatusStyle.key)
        scenes.append(Scene(name: "settings-menubar-account", size: CGSize(width: 500, height: 440),
                            view: AnyView(framed(MenuBarSettings(), model).defaultAppStorage(picked ?? .standard))))
        scenes.append(Scene(name: "settings-general", size: CGSize(width: 500, height: 560), view: framed(GeneralSettings(), model)))
        let chosen = UserDefaults(suiteName: "headroom-pictures")
        chosen?.set(30, forKey: ResetHabits.useBeforeKey)
        scenes.append(Scene(name: "settings-resets", size: CGSize(width: 500, height: 560),
                            view: AnyView(framed(GeneralSettings(), model).defaultAppStorage(chosen ?? .standard))))
        scenes.append(Scene(name: "settings-accounts", size: CGSize(width: 500, height: 420), view: framed(AccountsSettings(onAdd: {}, onSignIn: { _ in }), model)))
        let near = "192.168.1.20:8750"
        let end = Int64(Date.now.timeIntervalSince1970) + 540
        let checked = KotlinLong(value: end - 540)
        var hub: [(String, any HubState)] = [
            ("start", HubStateNotConnected(notice: nil, address: nil)),
            ("not-a-link", HubStateNotConnected(notice: .notalink, address: nil)),
            ("remove-in-dashboard", HubStateNotConnected(notice: .removeindashboard, address: near)),
            ("confirm", HubStateConfirm(addresses: [near, "hub.local:8750"])),
            ("contacting", HubStateContacting(address: near)),
            ("number", HubStateEnterNumber(address: near, deviceName: "Studio", endsAt: end, problem: nil, isChecking: false)),
            ("number-checking", HubStateEnterNumber(address: near, deviceName: "Studio", endsAt: end, problem: nil, isChecking: true)),
            ("leaving", HubStateLeaving.shared),
        ]
        hub += NumberProblem.entries.map {
            ("number-\($0.name)", HubStateEnterNumber(address: near, deviceName: "Studio", endsAt: end, problem: $0, isChecking: false))
        }
        hub += HubFailure.entries.map { ("failed-\($0.name)", HubStateFailed(address: near, reason: $0, hubVersion: "1.8.0")) }
        hub += HubHealth.entries.map {
            ("connected-\($0.name)", HubStateConnected(address: near, version: "1.8.0", health: $0, checkedAt: checked, isChecking: false, notice: nil, update: nil, outside: nil, publicName: $0 == .fine ? "hub.example.com" : nil))
        }
        hub += [
            ("update-ready", Fixtures.hub(.idle)), ("update-downloading", Fixtures.hub(.downloading)),
            ("update-restarting", Fixtures.hub(.restarting, health: .unreachable)),
            ("update-failed", Fixtures.hub(.failed, message: "Version 1.9.0 did not work here, so the hub still uses 1.8.0. The hub's log says more.")),
            ("update-too-old-failed", Fixtures.hub(.failed, message: "The hub could not download the new version. Its disk is full.", health: .hubtooold)),
            ("update-too-old", Fixtures.hub(.idle, health: .hubtooold)),
        ]
        scenes += hub.map { name, state in
            let model = Fixtures.model(Fixtures.typical())
            model.hubState = state
            return Scene(name: "hub-\(name)", size: CGSize(width: 500, height: name == "remove-in-dashboard" || name.hasPrefix("update-") ? 460 : 330), view: framed(HubSettings(), model))
        }
        let moves: [(String, HubMoveUi, Double)] = [
            ("waiting", Fixtures.move(), 620),
            ("sending", Fixtures.move(.sending), 380),
            ("asking", Fixtures.move(.asking), 380),
            ("asking-stuck", Fixtures.move(.asking, problem: .unreachable), 260),
            ("removing", Fixtures.move(.removing, waiting: []), 340),
            ("removing-stuck", Fixtures.move(.removing, problem: .couldnotremove, waiting: []), 420),
            ("not-moved", Fixtures.move(problem: .couldnotread, account: "Claude"), 500),
            ("done", Fixtures.move(waiting: [], moved: [Fixtures.moved("Claude")]), 420),
            ("done-notes", Fixtures.move(waiting: [], moved: [
                Fixtures.moved("Claude", wasOnHub: true), Fixtures.moved("Work", provider: "codex", isUnsure: true), Fixtures.moved("Z.AI", provider: "zai", keptLinks: ["zcode"]),
            ]), 560),
            ("done-known", Fixtures.move(waiting: [], moved: [
                Fixtures.moved("Claude", wasOnHub: true), Fixtures.moved("Work", provider: "codex", wasOnHub: true),
            ]), 420),
            ("known", Fixtures.move(waiting: Fixtures.waiting(onHub: ["claude", "codex", "zai"])), 620),
            ("some-known", Fixtures.move(waiting: Fixtures.waiting(onHub: ["claude", "zai"])), 660),
            ("lost", Fixtures.move(waiting: [], lost: ["Claude", "ChatGPT Codex"]), 460),
        ]
        scenes += moves.map { name, move, height in
            let model = Fixtures.onHub(Fixtures.typical())
            model.hubMove = move
            return Scene(name: "move-\(name)", size: CGSize(width: 500, height: height), view: framed(HubSettings(), model))
        }
        let typical = Fixtures.typical() + [Fixtures.account("claude", title: "Work", limits: [], resets: Fixtures.launchResets())]
        scenes.append(Scene(name: "hub-check-resets", size: CGSize(width: 500, height: 860),
                            view: framed(HubSettings(), Fixtures.onHub(typical, unchecked: [typical[0].id, typical[1].id, typical[typical.count - 1].id]))))
        let waiting = Fixtures.onHub(Fixtures.typical())
        waiting.hubMove = Fixtures.move()
        let selection = TabSelection()
        let tabs = HStack(spacing: 4) {
            ForEach(SettingsTab.allCases, id: \.self) { TabButton(tab: $0, selection: selection, model: waiting) {} }
        }
        let panel = PanelState(model: waiting)
        panel.isShown = true
        scenes.append(Scene(name: "panel-badge", size: CGSize(width: 420, height: 900), view: framed(PanelRoot().environment(panel), waiting)))
        scenes.append(Scene(name: "settings-tabs-badge", size: CGSize(width: 500, height: 80), view: framed(tabs, waiting)))
        for (name, off) in [("choice", Set<String>()), ("choice-some", ["codex", "zai"])] {
            let choice = Form { HubMoveChoice(accounts: Fixtures.waiting, off: off) {} }.formStyle(.grouped)
            scenes.append(Scene(name: "move-\(name)", size: CGSize(width: 500, height: 380), view: framed(choice, Fixtures.onHub([]))))
        }
        let someKnown = Form { HubMoveChoice(accounts: Fixtures.waiting(onHub: ["claude", "zai"])) {} }.formStyle(.grouped)
        scenes.append(Scene(name: "move-choice-known", size: CGSize(width: 500, height: 340), view: framed(someKnown, Fixtures.onHub([]))))
        scenes += [("general", CGSize(width: 500, height: 600), AnyView(GeneralSettings())),
                   ("accounts", CGSize(width: 500, height: 420), AnyView(AccountsSettings(onAdd: {}, onSignIn: { _ in })))].map { name, size, view in
            Scene(name: "settings-\(name)-hub", size: size, view: framed(view, Fixtures.onHub(Fixtures.typical())))
        }
        let zai = Fixtures.account("zai", title: "Z.AI", plan: "Pro", limits: [Limit()])
        scenes.append(Scene(name: "settings-general-hub-uses-resets", size: CGSize(width: 500, height: 660),
                            view: framed(GeneralSettings(), Fixtures.onHub(Fixtures.typical() + [zai], useResets: 30))))
        return scenes
    }

    private static func framed(_ view: some View, _ model: AppModel, _ permission: NotificationPermission) -> AnyView {
        AnyView(view.modifier(WindowEnvironment()).environment(model).environment(permission).background(Color(nsColor: .windowBackgroundColor)))
    }
}
