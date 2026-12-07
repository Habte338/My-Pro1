package com.example.update

import android.content.Context
import com.example.BuildConfig
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.remoteconfig.remoteConfig
import com.google.firebase.remoteconfig.remoteConfigSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URI

data class UpdatePromptState(
    val latestVersionCode: Long,
    val updateUrl: String
)

object AppUpdateEvaluator {
    const val KEY_LATEST_VERSION_CODE = "latest_version_code"
    const val KEY_UPDATE_URL = "update_url"

    fun evaluate(
        currentVersionCode: Int,
        latestVersionCode: Long,
        rawUpdateUrl: String
    ): UpdatePromptState? {
        if (latestVersionCode <= currentVersionCode.toLong()) return null
        val normalizedUrl = rawUpdateUrl.trim()
        if (!isSafeHttpsUrl(normalizedUrl)) return null
        return UpdatePromptState(
            latestVersionCode = latestVersionCode,
            updateUrl = normalizedUrl
        )
    }

    fun isSafeHttpsUrl(url: String): Boolean {
        if (url.isBlank()) return false
        return try {
            val uri = URI(url)
            uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }
}

class AppUpdateChecker(private val context: Context) {

    suspend fun checkForUpdate(
        currentVersionCode: Int = BuildConfig.VERSION_CODE
    ): UpdatePromptState? = withContext(Dispatchers.IO) {
        if (FirebaseApp.getApps(context).isEmpty()) return@withContext null
        try {
            val remoteConfig = Firebase.remoteConfig
            val settings = remoteConfigSettings {
                minimumFetchIntervalInSeconds = if (BuildConfig.DEBUG) 0L else 3600L
            }
            remoteConfig.setConfigSettingsAsync(settings).await()
            remoteConfig.setDefaultsAsync(
                mapOf(
                    AppUpdateEvaluator.KEY_LATEST_VERSION_CODE to currentVersionCode.toLong(),
                    AppUpdateEvaluator.KEY_UPDATE_URL to ""
                )
            ).await()

            // Non-blocking timeout so offline devices continue smoothly without waiting
            withTimeoutOrNull(8_000L) {
                remoteConfig.fetchAndActivate().await()
            }

            val latestCode = remoteConfig.getLong(AppUpdateEvaluator.KEY_LATEST_VERSION_CODE)
            val updateUrl = remoteConfig.getString(AppUpdateEvaluator.KEY_UPDATE_URL)
            AppUpdateEvaluator.evaluate(
                currentVersionCode = currentVersionCode,
                latestVersionCode = latestCode,
                rawUpdateUrl = updateUrl
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            null
        }
    }
}
