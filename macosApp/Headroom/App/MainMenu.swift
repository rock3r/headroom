import AppKit

/// The menu bar while a window of Headroom is in front. It also gives text fields their usual
/// shortcuts, which macOS takes from here.
@MainActor
enum MainMenu {
    static func make() -> NSMenu {
        let main = NSMenu()
        add(app(), to: main)
        add(file(), to: main)
        add(edit(), to: main)
        add(view(), to: main)
        let windows = window()
        add(windows, to: main)
        NSApp.windowsMenu = windows
        return main
    }

    private static func add(_ menu: NSMenu, to main: NSMenu) {
        let item = NSMenuItem(title: menu.title, action: nil, keyEquivalent: "")
        item.submenu = menu
        main.addItem(item)
    }

    private static func app() -> NSMenu {
        let menu = NSMenu(title: "Headroom")
        menu.addItem(item("About Headroom", #selector(NSApplication.orderFrontStandardAboutPanel(_:))))
        menu.addItem(item("Check for Updates…", #selector(AppDelegate.checkForUpdates)))
        menu.addItem(item("Open-Source Licences", #selector(AppDelegate.openLicences)))
        menu.addItem(.separator())
        menu.addItem(item("Settings…", #selector(AppDelegate.openSettings), ","))
        menu.addItem(.separator())
        menu.addItem(item("Hide Headroom", #selector(NSApplication.hide(_:)), "h"))
        menu.addItem(item("Hide Others", #selector(NSApplication.hideOtherApplications(_:)), "h", [.command, .option]))
        menu.addItem(item("Show All", #selector(NSApplication.unhideAllApplications(_:))))
        menu.addItem(.separator())
        menu.addItem(item("Quit Headroom", #selector(NSApplication.terminate(_:)), "q"))
        return menu
    }

    private static func file() -> NSMenu {
        let menu = NSMenu(title: String(localized: "File"))
        menu.addItem(item("Add Account…", #selector(AppDelegate.addAccount), "n"))
        menu.addItem(.separator())
        menu.addItem(item("Close Window", #selector(NSWindow.performClose(_:)), "w"))
        return menu
    }

    private static func edit() -> NSMenu {
        let menu = NSMenu(title: String(localized: "Edit"))
        // NSResponder has no Swift declaration for these two.
        menu.addItem(item("Undo", Selector(("undo:")), "z"))
        menu.addItem(item("Redo", Selector(("redo:")), "z", [.command, .shift]))
        menu.addItem(.separator())
        menu.addItem(item("Cut", #selector(NSText.cut(_:)), "x"))
        menu.addItem(item("Copy", #selector(NSText.copy(_:)), "c"))
        menu.addItem(item("Paste", #selector(NSText.paste(_:)), "v"))
        menu.addItem(item("Delete", #selector(NSText.delete(_:))))
        menu.addItem(item("Select All", #selector(NSText.selectAll(_:)), "a"))
        return menu
    }

    private static func view() -> NSMenu {
        let menu = NSMenu(title: String(localized: "View"))
        menu.addItem(item("Refresh", #selector(AppDelegate.refresh), "r"))
        return menu
    }

    private static func window() -> NSMenu {
        let menu = NSMenu(title: String(localized: "Window"))
        menu.addItem(item("Minimize", #selector(NSWindow.performMiniaturize(_:)), "m"))
        menu.addItem(item("Zoom", #selector(NSWindow.performZoom(_:))))
        menu.addItem(.separator())
        menu.addItem(item("Bring All to Front", #selector(NSApplication.arrangeInFront(_:))))
        return menu
    }

    private static func item(
        _ title: LocalizedStringResource, _ action: Selector, _ key: String = "",
        _ modifiers: NSEvent.ModifierFlags = .command
    ) -> NSMenuItem {
        let item = NSMenuItem(title: String(localized: title), action: action, keyEquivalent: key)
        item.keyEquivalentModifierMask = modifiers
        return item
    }
}
