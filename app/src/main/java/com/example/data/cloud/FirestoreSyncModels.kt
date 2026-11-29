package com.example.data.cloud

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties

@Keep
@IgnoreExtraProperties
data class CloudUserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val email: String = "",
    val displayName: String = "",
    val darkMode: Boolean = false,
    val offlineMode: Boolean = false,
    val localEncryption: Boolean = true,
    val sourceLang: String = "Auto-Detect",
    val targetLang: String = "English",
    val appVersion: String? = null,
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        val raw = mapOf<String, Any?>(
            "userId" to userId,
            "email" to email.take(200),
            "displayName" to displayName.take(120),
            "darkMode" to darkMode,
            "offlineMode" to offlineMode,
            "localEncryption" to localEncryption,
            "sourceLang" to sourceLang.ifBlank { "Auto-Detect" }.take(40),
            "targetLang" to targetLang.ifBlank { "English" }.take(40),
            "appVersion" to appVersion?.take(40),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        @Suppress("UNCHECKED_CAST")
        return raw.filterValues { it != null } as Map<String, Any>
    }

    fun toUpdateMap(): Map<String, Any> {
        val raw = mapOf<String, Any?>(
            "email" to email.take(200),
            "displayName" to displayName.take(120),
            "darkMode" to darkMode,
            "offlineMode" to offlineMode,
            "localEncryption" to localEncryption,
            "sourceLang" to sourceLang.ifBlank { "Auto-Detect" }.take(40),
            "targetLang" to targetLang.ifBlank { "English" }.take(40),
            "appVersion" to appVersion?.take(40),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        @Suppress("UNCHECKED_CAST")
        return raw.filterValues { it != null } as Map<String, Any>
    }
}

@Keep
@IgnoreExtraProperties
data class CloudStudyNote(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val amharicText: String = "",
    val englishTranslation: String = "",
    val durationSeconds: Long = 0L,
    val voiceClipName: String? = null,
    val clientTimestamp: Long = 0L,
    val clientUpdatedAt: Long = 0L,
    val deleted: Boolean = false,
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        val safeTitle = title.ifBlank { "Study Note" }.take(200)
        val raw = mapOf<String, Any?>(
            "userId" to userId,
            "title" to safeTitle,
            "amharicText" to amharicText.take(50000),
            "englishTranslation" to englishTranslation.take(50000),
            "durationSeconds" to durationSeconds.coerceIn(0L, 86400L),
            "voiceClipName" to voiceClipName?.takeIf { it.isNotBlank() }?.take(200),
            "clientTimestamp" to clientTimestamp.coerceAtLeast(0L),
            "clientUpdatedAt" to clientUpdatedAt.coerceAtLeast(0L),
            "deleted" to deleted,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        @Suppress("UNCHECKED_CAST")
        return raw.filterValues { it != null } as Map<String, Any>
    }

    fun toUpdateMap(): Map<String, Any> {
        val safeTitle = title.ifBlank { "Study Note" }.take(200)
        val raw = mapOf<String, Any?>(
            "title" to safeTitle,
            "amharicText" to amharicText.take(50000),
            "englishTranslation" to englishTranslation.take(50000),
            "durationSeconds" to durationSeconds.coerceIn(0L, 86400L),
            "voiceClipName" to voiceClipName?.takeIf { it.isNotBlank() }?.take(200),
            "clientUpdatedAt" to clientUpdatedAt.coerceAtLeast(0L),
            "deleted" to deleted,
            "updatedAt" to FieldValue.serverTimestamp()
        )
        @Suppress("UNCHECKED_CAST")
        return raw.filterValues { it != null } as Map<String, Any>
    }
}

@Keep
@IgnoreExtraProperties
data class CloudChatMessage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val role: String = "user",
    val text: String = "",
    val clientTimestamp: Long = 0L,
    val deleted: Boolean = false,
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        val safeRole = if (role == "model") "model" else "user"
        val safeText = text.ifBlank { "(empty)" }.take(20000)
        return mapOf(
            "userId" to userId,
            "role" to safeRole,
            "text" to safeText,
            "clientTimestamp" to clientTimestamp.coerceAtLeast(0L),
            "deleted" to deleted,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
    }

    fun toUpdateMap(): Map<String, Any> {
        val safeText = text.ifBlank { "(empty)" }.take(20000)
        return mapOf(
            "text" to safeText,
            "deleted" to deleted,
            "updatedAt" to FieldValue.serverTimestamp()
        )
    }
}

@Keep
@IgnoreExtraProperties
data class CloudFlashcardProgress(
    @DocumentId val id: String = "",
    val userId: String = "",
    val cardId: Long = 0L,
    val mastered: Boolean = false,
    val clientUpdatedAt: Long = 0L,
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "cardId" to cardId.coerceIn(0L, 10000L),
        "mastered" to mastered,
        "clientUpdatedAt" to clientUpdatedAt.coerceAtLeast(0L),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    )

    fun toUpdateMap(): Map<String, Any> = mapOf(
        "mastered" to mastered,
        "clientUpdatedAt" to clientUpdatedAt.coerceAtLeast(0L),
        "updatedAt" to FieldValue.serverTimestamp()
    )
}

@Keep
@IgnoreExtraProperties
data class CloudQuizScore(
    @DocumentId val id: String = "",
    val userId: String = "",
    val score: Long = 0L,
    val totalQuestions: Long = 1L,
    val percentage: Long = 0L,
    val clientTimestamp: Long = 0L,
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        val safeTotal = totalQuestions.coerceIn(1L, 1000L)
        val safeScore = score.coerceIn(0L, safeTotal)
        val safePct = percentage.coerceIn(0L, 100L)
        return mapOf(
            "userId" to userId,
            "score" to safeScore,
            "totalQuestions" to safeTotal,
            "percentage" to safePct,
            "clientTimestamp" to clientTimestamp.coerceAtLeast(0L),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
    }
}

@Keep
@IgnoreExtraProperties
data class CloudVoiceMetadata(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val fileName: String = "",
    val durationSeconds: Long = 0L,
    val sizeBytes: Long = 0L,
    val clientCreatedAt: Long = 0L,
    val clientUpdatedAt: Long = 0L,
    val deleted: Boolean = false,
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "name" to name.ifBlank { "Voice Clip" }.take(200),
        "fileName" to fileName.ifBlank { "voice.mp4" }.take(200),
        "durationSeconds" to durationSeconds.coerceIn(0L, 86400L),
        "sizeBytes" to sizeBytes.coerceIn(0L, 104857600L),
        "clientCreatedAt" to clientCreatedAt.coerceAtLeast(0L),
        "clientUpdatedAt" to clientUpdatedAt.coerceAtLeast(0L),
        "deleted" to deleted,
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    )

    fun toUpdateMap(): Map<String, Any> = mapOf(
        "name" to name.ifBlank { "Voice Clip" }.take(200),
        "durationSeconds" to durationSeconds.coerceIn(0L, 86400L),
        "sizeBytes" to sizeBytes.coerceIn(0L, 104857600L),
        "clientUpdatedAt" to clientUpdatedAt.coerceAtLeast(0L),
        "deleted" to deleted,
        "updatedAt" to FieldValue.serverTimestamp()
    )
}
