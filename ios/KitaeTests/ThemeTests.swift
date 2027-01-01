// Kitae for iPhone
// SPDX-License-Identifier: GPL-3.0-or-later

import Foundation
import Testing
import UIKit
@testable import Kitae

/// Settings › Theme, and in the welcome: System, Light, Dark and Black, kept under Kitae for
/// Android's names.
@MainActor
struct ThemeTests {
    /// UserDefaults of their own for each test, removed afterwards.
    private func withDefaults(_ body: (UserDefaults) throws -> Void) throws {
        let name = "KitaeTests.theme.\(UUID().uuidString)"
        let defaults = try #require(UserDefaults(suiteName: name))
        defer { defaults.removePersistentDomain(forName: name) }
        try body(defaults)
    }

    @Test func thePickerOffersEveryTheme() {
        // Settings and the welcome both show AppearanceRows.
        #expect(AppearanceRows.themes == [.system, .light, .dark, .black])
        #expect(AppearanceRows.themes.map(\.name) == ["System", "Light", "Dark", "Black"])
    }

    @Test func blackIsKeptAsBlack() {
        #expect(AppTheme.black.androidName == "Black")
        #expect(AppTheme(androidName: "Black") == .black)
        #expect(AppTheme(androidName: "black") == nil)
        #expect(AppTheme(AppTheme.black.core) == .black)
        for theme in AppTheme.allCases {
            #expect(AppTheme(androidName: theme.androidName) == theme)
        }
    }

    @Test func savedBlackComesBack() throws {
        try withDefaults { defaults in
            SettingsStore(defaults: defaults).save(AppSettings(theme: .black))
            #expect(defaults.string(forKey: "theme") == "Black")
            #expect(SettingsStore(defaults: defaults).load().theme == .black)
        }
    }

    @Test func aThemeNotKnownYetLeavesTheDefault() throws {
        // As a build from before Black reads "Black", or this one reads a theme added later.
        try withDefaults { defaults in
            defaults.set("Midnight", forKey: "theme")
            #expect(SettingsStore(defaults: defaults).load().theme == .system)
        }
        var settings = AppSettings(theme: .dark)
        settings.apply(backup: ["theme": .string("Midnight")])
        #expect(settings.theme == .dark)
    }

    @Test func backupsCarryBlack() {
        let preferences = AppSettings(theme: .black).backupPreferences(planChosen: false)
        #expect(preferences["theme"] == .string("Black"))
        var restored = AppSettings()
        restored.apply(backup: preferences)
        #expect(restored.theme == .black)
    }

    @Test func blackPickedInTheWelcomeStays() throws {
        try withDefaults { defaults in
            let model = AppModel(
                database: try KitaeDatabase.temporary(),
                restStore: .none,
                settingsStore: SettingsStore(defaults: defaults),
                backups: .none,
                liveActivities: false,
                restAlerts: false
            )
            model.welcomeIfNeeded()
            #expect(model.isWelcoming)
            model.settings.theme = .black
            model.finishWelcome()
            #expect(defaults.string(forKey: "theme") == "Black")
            #expect(SettingsStore(defaults: defaults).load().theme == .black)
        }
    }

    @Test func blackTakesWhatsBehindDownToBlack() {
        let dark = UITraitCollection(userInterfaceStyle: .dark)
        let black = UITraitCollection { traits in
            traits.userInterfaceStyle = .dark
            traits[BlackThemeTrait.self] = true
        }
        #expect(rgb(UIColor.paper, dark) == [0x14, 0x14, 0x0E])
        #expect(rgb(UIColor.paper, black) == [0x00, 0x00, 0x00])
        #expect(rgb(UIColor.card, black) == [0x11, 0x11, 0x10])
        #expect(rgb(UIColor.field, black) == [0x1E, 0x1D, 0x19])
        #expect(rgb(UIColor.dayOff, black) == [0x26, 0x25, 0x1F])
        // Light is as it was.
        #expect(rgb(UIColor.paper, UITraitCollection(userInterfaceStyle: .light)) == [0xFD, 0xF9, 0xF0])
    }

    /// The colour's red, green and blue out of 255 with `traits`.
    private func rgb(_ color: UIColor, _ traits: UITraitCollection) -> [Int] {
        var red: CGFloat = 0, green: CGFloat = 0, blue: CGFloat = 0, alpha: CGFloat = 0
        color.resolvedColor(with: traits).getRed(&red, green: &green, blue: &blue, alpha: &alpha)
        return [red, green, blue].map { Int(($0 * 255).rounded()) }
    }
}
