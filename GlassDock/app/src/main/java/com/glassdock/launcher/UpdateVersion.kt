package com.glassdock.launcher

/**
 * Semantic version parser, comparator, and SHA-256 helper for GitHub Release updates.
 */
object UpdateVersion {

    private val SHA256_REGEX = Regex("(?i)\\b([0-9a-f]{64})\\b")

    data class SemVer(
        val major: Int,
        val minor: Int,
        val patch: Int,
        val preRelease: String? = null
    ) : Comparable<SemVer> {

        override fun compareTo(other: SemVer): Int {
            if (major != other.major) return major.compareTo(other.major)
            if (minor != other.minor) return minor.compareTo(other.minor)
            if (patch != other.patch) return patch.compareTo(other.patch)
            return comparePreRelease(preRelease, other.preRelease)
        }

        private fun comparePreRelease(a: String?, b: String?): Int {
            if (a == b) return 0
            if (a == null) return 1 // Stable release > pre-release
            if (b == null) return -1

            val partsA = a.split(".")
            val partsB = b.split(".")
            val len = maxOf(partsA.size, partsB.size)
            for (i in 0 until len) {
                val segA = partsA.getOrNull(i) ?: return -1
                val segB = partsB.getOrNull(i) ?: return 1
                val numA = segA.toIntOrNull()
                val numB = segB.toIntOrNull()
                val cmp = when {
                    numA != null && numB != null -> numA.compareTo(numB)
                    numA != null -> -1
                    numB != null -> 1
                    else -> segA.compareTo(segB, ignoreCase = true)
                }
                if (cmp != 0) return cmp
            }
            return 0
        }
    }

    fun normalizeTag(raw: String): String {
        return raw.trim().removePrefix("v").removePrefix("V")
    }

    fun parse(raw: String): SemVer? {
        val cleaned = normalizeTag(raw)
        if (cleaned.isEmpty()) return null

        val hyphenIdx = cleaned.indexOf('-')
        val corePart = if (hyphenIdx >= 0) cleaned.substring(0, hyphenIdx) else cleaned
        val preRelease = if (hyphenIdx >= 0) {
            cleaned.substring(hyphenIdx + 1).substringBefore('+').takeIf { it.isNotBlank() }
        } else {
            null
        }

        val parts = corePart.substringBefore('+').split(".")
        if (parts.isEmpty() || parts.size > 4) return null

        val major = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
        val patch = parts.getOrNull(2)?.toIntOrNull() ?: 0
        if (major < 0 || minor < 0 || patch < 0) return null

        return SemVer(major, minor, patch, preRelease)
    }

    fun isNewer(remoteVersion: String, currentVersion: String): Boolean {
        val remote = parse(remoteVersion) ?: return false
        val current = parse(currentVersion) ?: return false
        return remote > current
    }

    fun parseSha256(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val normalized = raw.trim().removePrefix("sha256:").removePrefix("SHA256:")
        return SHA256_REGEX.find(normalized)?.groupValues?.get(1)?.lowercase()
    }
}
