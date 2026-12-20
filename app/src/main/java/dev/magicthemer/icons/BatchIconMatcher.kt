package dev.magicthemer.icons

import dev.magicthemer.ui.SearchQuery
import dev.magicthemer.ui.SearchText
import java.text.Normalizer
import java.util.Locale

/** Matches imported image filenames to candidate apps without guessing generic camera or AI names. */
object BatchIconMatcher {
    data class CandidateApp(val packageName: String, val label: String, val needsIcon: Boolean)

    private val NUMERIC_STEM = Regex("^\\d+$")
    private val GENERIC_NAME_PATTERNS = listOf(
        NUMERIC_STEM,
        Regex("^(?:img|pxl|dsc|vid|mov|pic|screenshot|download|untitled|generated|output|export|render|gemini[\\s_\\-]generated|chatgpt|dall|midjourney|flux)(?:[_\\-\\s].*|\\d*)$"),
        Regex("^(?:photo|image|screen)(?:[\\s_\\-(]*\\d+)*[\\s_\\-)]*$"),
        Regex("^\\d{4}[-_]?\\d{2}[-_]?\\d{2}.*$"),
        Regex("^[0-9a-f]{16,}$"),
    )

    /**
     * True when every filename stem is a redacted numeric media ID (4+ digits, optionally
     * prefixed with `image:` / `msf:` / `document:` from a content URI segment), as returned
     * by Android's redacted photo picker.
     */
    fun areAllRedactedNames(displayNames: List<String>): Boolean =
        displayNames.isNotEmpty() && displayNames.all { raw ->
            val segment = raw.substringAfterLast('/').substringAfterLast('\\').trim()
            val stripped = segment.replace(REDACTED_URI_PREFIX, "")
            val stem = stripped.substringBeforeLast('.').trim()
            stem.length >= 4 && NUMERIC_STEM.matches(stem)
        }

    private val REDACTED_URI_PREFIX = Regex("^(?:image|msf|document):", RegexOption.IGNORE_CASE)
    private val GENERIC_PKG_TAILS = setOf(
        "app", "android", "mobile", "free", "pro", "lite", "beta", "client", "main", "core", "release", "debug",
    )
    private val STRIP_PREFIXES = listOf("icon_", "ic_")
    private val STRIP_SUFFIXES = listOf("_icon", "_192", "_256", "_512", "_1024", "_png", "_app")
    private val SEPARATORS = Regex("[_\\-.\\s]+")
    private val NON_ALNUM = Regex("[^a-z0-9]+")
    private val DIACRITICS = Regex("\\p{M}+")

    /**
     * Returns one matched package name (or null) per entry in [displayNames].
     * Each package is assigned at most once, preferring uncovered apps on ties.
     */
    fun matchFilenames(displayNames: List<String>, apps: List<CandidateApp>): List<String?> {
        if (displayNames.isEmpty() || apps.isEmpty()) return List(displayNames.size) { null }
        val used = HashSet<String>()
        val prepared = apps.map { app ->
            PreparedApp(
                app = app,
                normLabel = compactAlnum(app.label),
                normPkg = compactAlnum(app.packageName),
                normPkgTail = compactAlnum(app.packageName.substringAfterLast('.')),
                searchTexts = listOf(SearchText.of(app.label), SearchText.of(app.packageName)),
            )
        }
        return displayNames.map { rawName ->
            val cleaned = normalizeFilename(rawName) ?: return@map null
            val compact = compactAlnum(cleaned)
            if (compact.length < 2) return@map null

            val available = prepared.filter { it.app.packageName !in used }
            if (available.isEmpty()) return@map null

            // Tier 1: exact normalized match against package name, label, or non-generic package tail.
            val exact = available.filter {
                it.normPkg == compact || it.normLabel == compact ||
                    (compact.length >= 3 && it.normPkgTail == compact && it.normPkgTail !in GENERIC_PKG_TAILS)
            }
            if (exact.isNotEmpty()) {
                val chosen = exact.sortedWith(
                    compareByDescending<PreparedApp> { it.normPkg == compact }
                        .thenByDescending { it.app.needsIcon }
                        .thenByDescending { it.normLabel == compact }
                        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.app.label },
                ).first()
                used += chosen.app.packageName
                return@map chosen.app.packageName
            }

            // Tier 2: unambiguous top SearchQuery match (higher score is better).
            val query = SearchQuery(cleaned.replace('_', ' '))
            if (query.isBlank) return@map null
            val scored = available.mapNotNull { candidate ->
                val score = query.score(candidate.searchTexts) ?: return@mapNotNull null
                candidate to score
            }.sortedWith(
                compareByDescending<Pair<PreparedApp, Int>> { it.second }
                    .thenByDescending { it.first.app.needsIcon }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.first.app.label },
            )
            if (scored.isEmpty()) return@map null
            val (best, bestScore) = scored[0]
            val unambiguous = scored.size == 1 ||
                bestScore > scored[1].second ||
                (best.app.needsIcon && !scored[1].first.app.needsIcon)
            // Require strong matches (leading/whole words or prefix; contains for missing apps).
            val minScore = if (best.app.needsIcon) 500 else 700
            if (!unambiguous || bestScore < minScore) return@map null
            used += best.app.packageName
            best.app.packageName
        }
    }

    internal fun normalizeFilename(raw: String): String? {
        var stem = raw.substringAfterLast('/').substringAfterLast('\\')
            .substringBeforeLast('.')
            .trim()
            .lowercase(Locale.ROOT)
        if (stem.isEmpty()) return null
        if (GENERIC_NAME_PATTERNS.any { it.matches(stem) }) return null

        stem = stem.replace(SEPARATORS, "_").trim('_')
        var changed = true
        while (changed && stem.isNotEmpty()) {
            changed = false
            for (prefix in STRIP_PREFIXES) {
                if (stem.startsWith(prefix)) {
                    stem = stem.removePrefix(prefix).trim('_')
                    changed = true
                }
            }
            for (suffix in STRIP_SUFFIXES) {
                if (stem.endsWith(suffix)) {
                    stem = stem.removeSuffix(suffix).trim('_')
                    changed = true
                }
            }
        }
        if (stem.length < 2 || stem in GENERIC_PKG_TAILS || GENERIC_NAME_PATTERNS.any { it.matches(stem) }) return null
        return stem
    }

    private fun compactAlnum(value: String): String =
        DIACRITICS.replace(Normalizer.normalize(value, Normalizer.Form.NFD), "")
            .lowercase(Locale.ROOT)
            .replace(NON_ALNUM, "")

    private class PreparedApp(
        val app: CandidateApp,
        val normLabel: String,
        val normPkg: String,
        val normPkgTail: String,
        val searchTexts: List<SearchText>,
    )
}
