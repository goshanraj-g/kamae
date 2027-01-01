// Kitae for iPhone
// SPDX-License-Identifier: GPL-3.0-or-later

import SwiftUI
import UIKit

/// Whether Settings › Theme is Black: the dark colours, with true black behind everything for
/// OLED screens. It's set on the windows beside the dark style (`RootView.apply`), so sheets,
/// alerts and the workout follow it too.
nonisolated struct BlackThemeTrait: UITraitDefinition {
    static let defaultValue = false
    static let affectsColorAppearance = true
    static let name = "BlackTheme"
    static let identifier = "ca.gureet.kitae.blackTheme"
}

nonisolated extension UITraitCollection {
    var isBlackTheme: Bool { self[BlackThemeTrait.self] }
}

/// The same, where SwiftUI's views look for it.
nonisolated struct BlackThemeKey: UITraitBridgedEnvironmentKey {
    static let defaultValue = false

    static func read(from traitCollection: UITraitCollection) -> Bool {
        traitCollection.isBlackTheme
    }

    static func write(to mutableTraits: inout any UIMutableTraits, value: Bool) {
        mutableTraits[BlackThemeTrait.self] = value
    }
}

nonisolated extension EnvironmentValues {
    var isBlackTheme: Bool {
        get { self[BlackThemeKey.self] }
        set { self[BlackThemeKey.self] = newValue }
    }
}

/// The colours behind things, which the Black theme takes down to black: each is its colour set's
/// (`PaperStandard` and so on, light and dark) but for Black. Kitae for Android's `KitaeColors.Black`
/// has the same. Text keeps the dark colours, and reads at 7:1 or more on each.
nonisolated extension UIColor {
    /// Every screen's background.
    static let paper = behind("PaperStandard", black: 0x000000)
    /// Cards and list rows.
    static let card = behind("CardStandard", black: 0x111110)
    /// Set fields, chips, choice bars.
    static let field = behind("FieldStandard", black: 0x1E1D19)
    /// Empty squares in the activity grid.
    static let dayOff = behind("DayOffStandard", black: 0x26251F)

    /// The colour set `name`, or `black` (as 0xRRGGBB) with the Black theme.
    private static func behind(_ name: String, black: UInt32) -> UIColor {
        UIColor { traits in
            if traits.isBlackTheme {
                return UIColor(
                    red: CGFloat((black >> 16) & 0xFF) / 255,
                    green: CGFloat((black >> 8) & 0xFF) / 255,
                    blue: CGFloat(black & 0xFF) / 255,
                    alpha: 1
                )
            }
            return (UIColor(named: name) ?? .systemBackground).resolvedColor(with: traits)
        }
    }
}

nonisolated extension Color {
    static let paper = Color(uiColor: .paper)
    static let card = Color(uiColor: .card)
    static let field = Color(uiColor: .field)
    static let dayOff = Color(uiColor: .dayOff)
}

nonisolated extension ShapeStyle where Self == Color {
    static var paper: Color { Color.paper }
    static var card: Color { Color.card }
    static var field: Color { Color.field }
    static var dayOff: Color { Color.dayOff }
}
