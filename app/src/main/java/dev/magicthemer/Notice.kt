package dev.magicthemer

/**
 * A user-facing warning or failure raised by code without Android resources.
 * The UI translates [kind] with string resources; [english] is the fallback
 * for logs and tests. [args] fill the message's placeholders in order.
 */
data class Notice(val kind: Kind, val args: List<Any> = emptyList()) {
    enum class Kind {
        // Icon pack warnings
        PACK_CALENDAR_SNAPSHOT,
        PACK_FALLBACK_STYLE,
        PACK_DYNAMIC_CLOCK,
        PACK_SKIPPED_MAPPINGS,
        PACK_SKIPPED_DRAWABLES,
        PACK_NO_APPFILTER,
        PACK_MISSING_RESOURCES,
        PACK_XML_UNREADABLE,
        // Imported theme notes
        THEME_NO_STATIC_ICONS,
        THEME_SEVERAL_ICON_PATHS,
        THEME_REPAIRABLE,
        // Failures
        PACK_NO_METADATA,
        THEME_NOT_A_THEME,
        THEME_NO_ICONS_MODULE,
        THEME_FILE_TOO_LARGE,
        THEME_CANNOT_OPEN,
        THEME_SOURCE_CHANGED,
        THEME_EXPORT_TOO_LARGE,
        THEME_ICONS_TOO_LARGE,
        THEME_ICON_LIMIT,
    }

    val english: String get() = when (kind) {
        Kind.PACK_CALENDAR_SNAPSHOT -> "Calendar icons can export daily live HONOR calendar sprites (days 1–31), plus a static snapshot for day ${args[0]}."
        Kind.PACK_FALLBACK_STYLE -> "This pack defines fallback backgrounds, masks or scaling for unmapped apps."
        Kind.PACK_DYNAMIC_CLOCK -> "Dynamic clocks are exported as a static drawable; the hands do not update."
        Kind.PACK_SKIPPED_MAPPINGS -> "${args[0]} invalid or unsupported icon mappings were skipped (${args[1]} component identifiers, ${args[2]} drawable names)."
        Kind.PACK_SKIPPED_DRAWABLES -> "${args[0]} invalid drawable.xml icon names were skipped."
        Kind.PACK_NO_APPFILTER -> "No readable appfilter.xml was found; browse the artwork and assign icons to apps manually."
        Kind.PACK_MISSING_RESOURCES -> "${args[0]} catalogue resources are missing from the installed icon pack. Choose another icon for affected apps."
        Kind.PACK_XML_UNREADABLE -> "${args[0]}.xml could not be read from ${args[1]} (${args[2]})."
        Kind.THEME_NO_STATIC_ICONS -> "No static package PNG icons were found; dynamic icons and configuration are preserved."
        Kind.THEME_SEVERAL_ICON_PATHS -> "Some packages have several icon paths; replacements update each matching path."
        Kind.THEME_REPAIRABLE -> "This minimal legacy theme can be converted to the experimental HONOR compatibility profile."
        Kind.PACK_NO_METADATA -> "No readable icon metadata was found in ${args[0]}. ${args.getOrNull(1) ?: ""}".trim()
        Kind.THEME_NOT_A_THEME -> "This file is not a theme: it has no description.xml."
        Kind.THEME_NO_ICONS_MODULE -> "Theme has no extensionless icons ZIP module."
        Kind.THEME_FILE_TOO_LARGE -> "Theme file is missing or exceeds 280 MiB."
        Kind.THEME_CANNOT_OPEN -> "Cannot open this theme: ${args[0]}"
        Kind.THEME_SOURCE_CHANGED -> "Source theme changed; import it again."
        Kind.THEME_EXPORT_TOO_LARGE -> "Packed theme data exceeds the 512 MiB import limit; select fewer icons or use smaller previews."
        Kind.THEME_ICONS_TOO_LARGE -> "Rendered icons exceed 220 MiB. Turn Whole icon pack off."
        Kind.THEME_ICON_LIMIT -> "This theme has too many or too large icons for this change. The limits are 20,000 files and 220 MiB."
    }

    override fun toString(): String = english
}

/** A failure whose message the UI can translate. */
class NoticeException(val notice: Notice, cause: Throwable? = null) : IllegalArgumentException(notice.english, cause)
