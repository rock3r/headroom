import CoreText
import SwiftUI
import UIKit

/// One rounded family for the app, widgets and native controls that expose font attributes.
enum Allo {
    enum Role {
        case text, heading, number, code

        var weight: CGFloat {
            switch self {
            case .text: 400
            case .heading, .code: 700
            case .number: 800
            }
        }
    }

    static func font(_ role: Role, size: CGFloat, weight: CGFloat? = nil, bold: Bool = false) -> UIFont {
        let variations: [NSNumber: CGFloat] = [
            0x77676874: min(900, (weight ?? role.weight) + (bold ? 200 : 0)), // wght
            0x524F4E44: 100, // ROND
            0x6F70737A: min(32, max(9, size)), // opsz: text spacing at small sizes, display above 32pt
        ]
        var attributes: [CFString: Any] = [
            kCTFontNameAttribute: "AlloVariable-Regular",
            kCTFontVariationAttribute: variations,
        ]
        // Request natural widths except for sign-in codes. System timer text can override this.
        var features: [[CFString: Any]] = [[
            kCTFontFeatureTypeIdentifierKey: kNumberSpacingType,
            kCTFontFeatureSelectorIdentifierKey: role == .code ? kMonospacedNumbersSelector : kProportionalNumbersSelector,
        ]]
        if role == .code {
            // Allo's disambiguated I, l, 1 and 0 make device codes safe to transcribe.
            features.append([
                kCTFontOpenTypeFeatureTag: "ss02",
                kCTFontOpenTypeFeatureValue: 1,
            ])
        }
        attributes[kCTFontFeatureSettingsAttribute] = features
        let descriptor = CTFontDescriptorCreateWithAttributes(attributes as CFDictionary)
        return CTFontCreateWithFontDescriptor(descriptor, size, nil) as UIFont
    }
}

private struct AlloFont: ViewModifier {
    let role: Allo.Role
    let weight: CGFloat?
    let leadingRatio: CGFloat
    @ScaledMetric private var size: CGFloat
    @Environment(\.legibilityWeight) private var legibilityWeight

    init(role: Allo.Role, size: CGFloat, relativeTo style: Font.TextStyle, weight: CGFloat? = nil) {
        self.role = role
        self.weight = weight
        leadingRatio = style.appleLeading / style.appleSize
        _size = ScaledMetric(wrappedValue: size, relativeTo: style)
    }

    func body(content: Content) -> some View {
        let font = Allo.font(role, size: size, weight: weight, bold: legibilityWeight == .bold)
        // SwiftUI applies Apple's leading only to SF, so wrapped Allo lines would sit about 2pt closer.
        let extra = max(0, leadingRatio * size - font.lineHeight)
        return content.font(Font(font)).lineSpacing(extra)
    }
}

private extension Font.TextStyle {
    /// Default sizes from Apple's type scale, at the Large content size.
    var appleSize: CGFloat {
        switch self {
        case .largeTitle: 34
        case .title: 28
        case .title2: 22
        case .title3: 20
        case .headline, .body: 17
        case .callout: 16
        case .subheadline: 15
        case .footnote: 13
        case .caption: 12
        case .caption2: 11
        @unknown default: 17
        }
    }

    /// Line heights from Apple's type scale, at the Large content size.
    var appleLeading: CGFloat {
        switch self {
        case .largeTitle: 41
        case .title: 34
        case .title2: 28
        case .title3: 25
        case .headline, .body: 22
        case .callout: 21
        case .subheadline: 20
        case .footnote: 18
        case .caption: 16
        case .caption2: 13
        @unknown default: 22
        }
    }
}

extension View {
    func alloFont(_ role: Allo.Role, size: CGFloat, relativeTo style: Font.TextStyle) -> some View {
        modifier(AlloFont(role: role, size: size, relativeTo: style))
    }

    /// The title above a group of cards: bold and primary on every content screen, as on Android.
    func sectionTitle() -> some View {
        alloFont(.title3, weight: 700).foregroundStyle(.primary).textCase(nil)
    }

    /// Match the existing semantic sizes and Dynamic Type curves, without reverting to SF.
    func alloFont(_ style: Font.TextStyle, weight: CGFloat? = nil) -> some View {
        modifier(AlloFont(role: style == .headline ? .heading : .text, size: style.appleSize,
                          relativeTo: style, weight: weight))
    }
}
