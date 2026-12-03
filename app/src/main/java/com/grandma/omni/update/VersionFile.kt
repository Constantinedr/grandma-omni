package com.grandma.omni.update

/**
 * Reads `version.txt`, which CI publishes next to `omni.apk` in the "latest" release:
 *
 * ```
 * versionCode=45
 * ```
 *
 * Returns the versionCode, or null if the file has none (or not a positive number).
 * Blank lines, `#` comments and unknown keys are ignored.
 */
internal fun parseVersionFile(text: String): Long? {
    for (raw in text.removePrefix("﻿").lineSequence()) {
        val line = raw.trim()
        if (line.isEmpty() || line.startsWith("#")) continue
        val eq = line.indexOf('=')
        if (eq <= 0) continue
        if (line.substring(0, eq).trim() == "versionCode") {
            return line.substring(eq + 1).trim().toLongOrNull()?.takeIf { it > 0 }
        }
    }
    return null
}
