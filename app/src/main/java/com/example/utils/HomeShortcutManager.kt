package com.example.utils

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.example.MainActivity
import com.example.R

enum class AppShortcutTarget(
    val shortcutId: String,
    val extraValue: String,
    val shortLabelRes: Int,
    val longLabelRes: Int
) {
    OCR(
        shortcutId = "abyssinia_shortcut_ocr",
        extraValue = "ocr",
        shortLabelRes = R.string.shortcut_ocr_short_label,
        longLabelRes = R.string.shortcut_ocr_long_label
    ),
    VOICE(
        shortcutId = "abyssinia_shortcut_voice",
        extraValue = "voice",
        shortLabelRes = R.string.shortcut_voice_short_label,
        longLabelRes = R.string.shortcut_voice_long_label
    );

    companion object {
        fun fromExtraValue(value: String?): AppShortcutTarget? {
            if (value.isNullOrBlank()) return null
            return entries.firstOrNull { it.extraValue.equals(value.trim(), ignoreCase = true) }
        }
    }
}

/**
 * Pins and parses Android launcher shortcuts for jumping straight into OCR or Voice tabs.
 */
object HomeShortcutManager {
    const val EXTRA_SHORTCUT_DESTINATION = "com.example.extra.SHORTCUT_DESTINATION"

    fun buildLaunchIntent(context: Context, target: AppShortcutTarget): Intent {
        return Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            putExtra(EXTRA_SHORTCUT_DESTINATION, target.extraValue)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
    }

    fun extractShortcutTarget(intent: Intent?): AppShortcutTarget? {
        if (intent == null) return null
        return AppShortcutTarget.fromExtraValue(intent.getStringExtra(EXTRA_SHORTCUT_DESTINATION))
    }

    fun consumeShortcutTarget(intent: Intent?): AppShortcutTarget? {
        val target = extractShortcutTarget(intent) ?: return null
        intent?.removeExtra(EXTRA_SHORTCUT_DESTINATION)
        return target
    }

    fun isPinSupported(context: Context): Boolean {
        return try {
            ShortcutManagerCompat.isRequestPinShortcutSupported(context)
        } catch (_: Exception) {
            false
        }
    }

    fun requestPinShortcut(context: Context, target: AppShortcutTarget): Boolean {
        if (!isPinSupported(context)) return false
        return try {
            val shortcutInfo = ShortcutInfoCompat.Builder(context, target.shortcutId)
                .setShortLabel(context.getString(target.shortLabelRes))
                .setLongLabel(context.getString(target.longLabelRes))
                .setIcon(IconCompat.createWithResource(context, R.drawable.abyssinia_study_icon))
                .setIntent(buildLaunchIntent(context, target))
                .build()
            ShortcutManagerCompat.requestPinShortcut(context, shortcutInfo, null)
        } catch (_: Exception) {
            false
        }
    }
}
