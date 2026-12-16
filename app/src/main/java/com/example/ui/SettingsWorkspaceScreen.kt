package com.example.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.R
import com.example.audio.TtsVoicePreset
import com.example.data.cloud.CloudSyncUiState
import com.example.utils.AppShortcutTarget
import com.example.utils.ByokProvider

@Composable
fun SettingsWorkspaceScreen(
    viewModel: WorkspaceViewModel,
    onSignOut: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()

    val isDarkMode by viewModel.isDarkMode.collectAsStateWithLifecycle()
    val isOfflineMode by viewModel.isOfflineMode.collectAsStateWithLifecycle()
    val isLocalEncryption by viewModel.isLocalEncryptionActive.collectAsStateWithLifecycle()
    val sourceLang by viewModel.selectedSourceLang.collectAsStateWithLifecycle()
    val targetLang by viewModel.selectedTargetLang.collectAsStateWithLifecycle()
    val transcriptions by viewModel.transcriptionsList.collectAsStateWithLifecycle()
    val chatMessages by viewModel.chatMessagesList.collectAsStateWithLifecycle()
    val securityStatus by viewModel.securityStatus.collectAsStateWithLifecycle()
    val authenticatedUser by viewModel.authenticatedUser.collectAsStateWithLifecycle()
    val cloudSyncState by viewModel.cloudSyncState.collectAsStateWithLifecycle()

    val byokKeys by viewModel.byokKeys.collectAsStateWithLifecycle()
    val isByokValidating by viewModel.isByokValidating.collectAsStateWithLifecycle()
    val byokFeedback by viewModel.byokFeedbackMessage.collectAsStateWithLifecycle()
    val ocrEngineMode by viewModel.ocrEngineMode.collectAsStateWithLifecycle()
    val ocrLanguagePacks by viewModel.ocrLanguagePacks.collectAsStateWithLifecycle()
    val speakerLabelsEnabled by viewModel.speakerLabelsEnabled.collectAsStateWithLifecycle()
    val ttsVoicePreset by viewModel.ttsVoicePreset.collectAsStateWithLifecycle()
    val geminiTtsEnabled by viewModel.geminiTtsEnabled.collectAsStateWithLifecycle()
    val ttsSynthesizing by viewModel.ttsSynthesizing.collectAsStateWithLifecycle()
    val ttsPlayingKey by viewModel.ttsPlayingKey.collectAsStateWithLifecycle()

    var showOcrEngineSheet by remember { mutableStateOf(false) }
    var showOcrEngineInfoDialog by remember { mutableStateOf(false) }

    var selectedProvider by remember { mutableStateOf(ByokProvider.GEMINI) }
    var byokNickname by remember { mutableStateOf("") }
    var byokApiKey by remember { mutableStateOf("") }
    var byokModelId by remember { mutableStateOf("") }
    var showRawApiKey by remember { mutableStateOf(false) }
    var verifyOnlineBeforeSaving by remember { mutableStateOf(false) }

    var showRestoreDialog by remember { mutableStateOf(false) }
    var restoreInputJson by remember { mutableStateOf("") }
    var restorePassphrase by remember { mutableStateOf("") }

    var showPlaintextWarningDialog by remember { mutableStateOf(false) }
    var showPassphraseExportDialog by remember { mutableStateOf(false) }
    var exportPassphrase by remember { mutableStateOf("") }

    var showClearChatDialog by remember { mutableStateOf(false) }

    val activeByokKey = remember(byokKeys) {
        byokKeys.firstOrNull { it.isActive } ?: byokKeys.firstOrNull()
    }

    LaunchedEffect(byokFeedback) {
        if (byokFeedback?.first == true && byokKeys.isNotEmpty()) {
            byokApiKey = ""
            byokNickname = ""
            byokModelId = ""
            showRawApiKey = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(scrollState)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Section: Google Account Cloud Sync & Wireless Updates
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("account_sync_card"),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("☁️", fontSize = 20.sp)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Account Sync & Wireless Updates", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                    Surface(
                        color = when (cloudSyncState) {
                            is CloudSyncUiState.Synced -> Color(0xFF10B981).copy(alpha = 0.14f)
                            is CloudSyncUiState.Syncing -> MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            is CloudSyncUiState.Error -> Color(0xFFEF4444).copy(alpha = 0.14f)
                            CloudSyncUiState.LocalOnly -> MaterialTheme.colorScheme.surfaceVariant
                        },
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        val badgeText = when (val st = cloudSyncState) {
                            is CloudSyncUiState.Synced -> "Synced"
                            is CloudSyncUiState.Syncing -> "Syncing..."
                            is CloudSyncUiState.Error -> "Sync Error"
                            CloudSyncUiState.LocalOnly -> "Local Only"
                        }
                        Text(
                            text = badgeText,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = when (cloudSyncState) {
                                is CloudSyncUiState.Synced -> Color(0xFF047857)
                                is CloudSyncUiState.Syncing -> MaterialTheme.colorScheme.primary
                                is CloudSyncUiState.Error -> Color(0xFFB91C1C)
                                CloudSyncUiState.LocalOnly -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = authenticatedUser?.let { "Signed in as ${it.email.ifBlank { it.displayName }}" }
                            ?: "Not signed in to Google Account",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        modifier = Modifier.testTag("settings_account_email_text")
                    )
                    Text(
                        text = when (val st = cloudSyncState) {
                            is CloudSyncUiState.Synced -> "${st.summary} • Notes, flashcards, quiz scores, Tutor chat, voice clip list & dark mode restore after reinstall."
                            is CloudSyncUiState.Syncing -> "Synchronizing your study workspace with Firestore..."
                            is CloudSyncUiState.Error -> st.message
                            CloudSyncUiState.LocalOnly -> "Notes remain in on-device Room database until signed in with Google."
                        },
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { viewModel.triggerCloudSyncNow() },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("settings_sync_now_button"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("☁️ Sync Now", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    if (authenticatedUser != null || onSignOut != null) {
                        OutlinedButton(
                            onClick = { onSignOut?.invoke() },
                            border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.5f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFEF4444)),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("settings_sign_out_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Sign Out", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.08f))

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "📲 Wireless Updates (No USB Required)",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp
                    )
                    Text(
                        text = "Installed Version: v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE}). Deploy new builds wirelessly via Google Play Internal Testing or Firebase App Distribution — no sideload APK permissions needed, and your synced study data stays preserved under your Google login.",
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Section: Security & Keystore Diagnostic (Reads dynamic runtime configuration & KeyInfo)
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("🛡️", fontSize = 20.sp)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Security & Keystore Status", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                    IconButton(
                        onClick = { viewModel.refreshSecurityStatus() },
                        modifier = Modifier.testTag("refresh_security_button")
                    ) {
                        Text("🔄", fontSize = 16.sp)
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))

                // Item 1: Built-in Firebase AI Logic + Optional User BYOK Override
                SecurityStatusRow(
                    label = "AI Authentication",
                    status = if (activeByokKey != null) {
                        "Active: ${activeByokKey.provider.displayName} (${activeByokKey.maskedKey})"
                    } else {
                        "Built-in Gemini AI Active (Firebase AI Logic)"
                    },
                    detail = if (activeByokKey != null) {
                        "Custom BYOK override • Encrypted via KeyStore AES-256-GCM • Sent via request header only"
                    } else {
                        "No API key required • Protected by Firebase App Check • Optional BYOK override below"
                    },
                    isSecure = true
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.08f))

                // Item 2: Android KeyStore Hardware AES-256-GCM (Queried from KeyInfo)
                SecurityStatusRow(
                    label = "Hardware KeyStore Status",
                    status = securityStatus.statusSummary,
                    detail = "Security Level: ${securityStatus.securityLevel} • Alias: ${securityStatus.keyAlias} • ${securityStatus.perNoteIvSize}B IV/note",
                    isSecure = securityStatus.isHardwareBacked || securityStatus.algorithm.contains("AES")
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.08f))

                // Item 3: HTTP Request Logging
                SecurityStatusRow(
                    label = "HTTP Request Logging",
                    status = "Disabled (Level.NONE)",
                    detail = "URLs, auth headers, and request/response bodies are never logged",
                    isSecure = true
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.08f))

                // Item 4: Notes At Rest Encryption
                SecurityStatusRow(
                    label = "Database At-Rest Encryption",
                    status = if (isLocalEncryption) "AES-GCM Active" else "Plaintext Storage",
                    detail = if (isLocalEncryption) "Per-note 12-byte random IV with 128-bit authentication tag" else "Enable in preferences below for AES-GCM note encryption",
                    isSecure = isLocalEncryption
                )
            }
        }

        // Section: Bring Your Own Key (BYOK) Management
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("🔑", fontSize = 20.sp)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Bring Your Own Key (BYOK)", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }

                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Built-in Gemini AI works out of the box via Firebase AI Logic (no key required). Optionally add a custom BYOK key below to override the provider or model—encrypted on-device with Android KeyStore AES-256-GCM and never bundled in the APK.",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 16.sp
                )

                Spacer(modifier = Modifier.height(12.dp))
                Text("AI Provider:", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(modifier = Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ByokProvider.entries.forEach { provider ->
                        FilterChip(
                            selected = selectedProvider == provider,
                            onClick = {
                                selectedProvider = provider
                                viewModel.clearByokFeedback()
                            },
                            label = {
                                Text(
                                    text = when (provider) {
                                        ByokProvider.GEMINI -> "Gemini"
                                        ByokProvider.OPENAI -> "OpenAI"
                                        ByokProvider.ANTHROPIC -> "Claude"
                                    },
                                    fontSize = 11.sp
                                )
                            },
                            modifier = Modifier.testTag("byok_provider_${provider.id}"),
                            shape = RoundedCornerShape(10.dp)
                        )
                    }
                }

                if (!selectedProvider.supportsMultimodal) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "${selectedProvider.displayName} supports Tutor AI chat, visual OCR & text translation. Voice audio transcription requires an active Gemini key.",
                        fontSize = 10.sp,
                        color = Color(0xFFB45309)
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = byokNickname,
                    onValueChange = { byokNickname = it },
                    label = { Text("Nickname (Optional)", fontSize = 12.sp) },
                    placeholder = { Text("e.g. Personal Study Key", fontSize = 12.sp) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("byok_nickname_input"),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp)
                )

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedTextField(
                    value = byokApiKey,
                    onValueChange = {
                        byokApiKey = it
                        viewModel.clearByokFeedback()
                    },
                    label = { Text("API Key (Required)", fontSize = 12.sp) },
                    placeholder = { Text("Paste your provider API key...", fontSize = 12.sp) },
                    visualTransformation = if (showRawApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        TextButton(
                            onClick = { showRawApiKey = !showRawApiKey },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("byok_toggle_visibility_button")
                        ) {
                            Text(if (showRawApiKey) "Hide" else "Show", fontSize = 11.sp)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("byok_api_key_input"),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp)
                )

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedTextField(
                    value = byokModelId,
                    onValueChange = { byokModelId = it },
                    label = {
                        Text(
                            text = if (selectedProvider == ByokProvider.GEMINI) "Model ID (Optional)" else "Model ID (Required)",
                            fontSize = 12.sp
                        )
                    },
                    placeholder = {
                        Text(
                            text = if (selectedProvider == ByokProvider.GEMINI) {
                                "Default: ${selectedProvider.defaultModel}"
                            } else {
                                "Enter model ID from your provider account"
                            },
                            fontSize = 12.sp
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("byok_model_input"),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp)
                )

                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = verifyOnlineBeforeSaving,
                        onCheckedChange = { verifyOnlineBeforeSaving = it },
                        modifier = Modifier.testTag("byok_verify_online_checkbox")
                    )
                    Text(
                        text = "Verify key online with provider before saving",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Button(
                    onClick = {
                        if (verifyOnlineBeforeSaving) {
                            viewModel.addAndValidateByokKey(
                                provider = selectedProvider,
                                rawApiKey = byokApiKey,
                                nickname = byokNickname,
                                modelId = byokModelId
                            )
                        } else {
                            viewModel.saveAndEncryptByokKey(
                                provider = selectedProvider,
                                rawApiKey = byokApiKey,
                                nickname = byokNickname,
                                modelId = byokModelId
                            )
                        }
                    },
                    enabled = byokApiKey.isNotBlank() && !isByokValidating,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("byok_add_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    if (isByokValidating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (verifyOnlineBeforeSaving) "Verifying & Encrypting..." else "Encrypting Key...",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    } else {
                        Text(
                            text = if (verifyOnlineBeforeSaving) "Verify, Encrypt & Save Key" else "Save & Encrypt Key",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                byokFeedback?.let { (isSuccess, msg) ->
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        color = if (isSuccess) Color(0xFF10B981).copy(alpha = 0.12f) else Color(0xFFEF4444).copy(alpha = 0.12f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("byok_feedback_banner")
                    ) {
                        Text(
                            text = msg,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isSuccess) Color(0xFF047857) else Color(0xFFB91C1C),
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                if (byokKeys.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Text("Saved Keys (Full key is never displayed again):", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(modifier = Modifier.height(8.dp))

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        byokKeys.forEach { entry ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (entry.isActive) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (entry.isActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                                    else MaterialTheme.colorScheme.outline.copy(alpha = 0.12f)
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(entry.nickname, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                            if (entry.isActive) {
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    "ACTIVE",
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        }
                                        Text(
                                            text = "${entry.provider.displayName} • ${entry.maskedKey}${if (entry.modelId.isNotBlank()) " • ${entry.modelId}" else ""}",
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    TextButton(
                                        onClick = { viewModel.verifySavedByokKey(entry.id) },
                                        enabled = !isByokValidating,
                                        modifier = Modifier.testTag("byok_verify_button_${entry.id}")
                                    ) {
                                        Text("Verify", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    }

                                    if (!entry.isActive) {
                                        TextButton(
                                            onClick = { viewModel.selectActiveByokKey(entry.id) },
                                            modifier = Modifier.testTag("byok_activate_button_${entry.id}")
                                        ) {
                                            Text("Use", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }

                                    TextButton(
                                        onClick = { viewModel.deleteByokKey(entry.id) },
                                        colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFFEF4444)),
                                        modifier = Modifier.testTag("byok_delete_button_${entry.id}")
                                    ) {
                                        Text("Delete", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Section: Study & Language Preferences
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("⚙️", fontSize = 20.sp)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Study & App Preferences", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Dark mode toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Dark Theme", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text("Switch between high-contrast dark and light modes", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(
                        checked = isDarkMode,
                        onCheckedChange = { viewModel.toggleDarkMode() },
                        modifier = Modifier.testTag("settings_dark_mode_switch")
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.08f))

                // Local Encryption toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Encrypt Notes on Save", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text("Applies hardware AES-GCM encryption before writing to disk", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = isLocalEncryption, onCheckedChange = { viewModel.toggleLocalEncryption() })
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.08f))

                // Offline mode toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Offline Mode", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text("Uses on-device cached Ethiopian linguistic dictionaries", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = isOfflineMode, onCheckedChange = { viewModel.toggleOfflineMode() })
                }
            }
        }

        // Section: Language Selection
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("🌍", fontSize = 20.sp)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Language Configuration", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text("Primary Ethiopian Language:", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(modifier = Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Amharic", "Tigrinya", "Oromo", "Somali").forEach { lang ->
                        FilterChip(
                            selected = sourceLang == lang,
                            onClick = { viewModel.updateSelectedSourceLang(lang) },
                            label = { Text(lang, fontSize = 11.sp) },
                            shape = RoundedCornerShape(10.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Text("Default Translation Target:", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(modifier = Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("English", "Arabic", "French", "None").forEach { lang ->
                        FilterChip(
                            selected = targetLang == lang,
                            onClick = { viewModel.updateSelectedTargetLang(lang) },
                            label = { Text(lang, fontSize = 11.sp) },
                            shape = RoundedCornerShape(10.dp)
                        )
                    }
                }
            }
        }

        // Section: Data Backup, Storage & Maintenance
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("💾", fontSize = 20.sp)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Database & Backup Management", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Backup Format: Plaintext JSON (for portability) or Passphrase-Protected (PBKDF2 + AES-GCM).",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(12.dp))

                // Stats badges
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        modifier = Modifier.weight(1f),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("${transcriptions.size}", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            Text("Saved Notes", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    Surface(
                        modifier = Modifier.weight(1f),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("${chatMessages.size}", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
                            Text("Chat Messages", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Option A: Export Plaintext Backup Button (With Mandatory Warning)
                Button(
                    onClick = { showPlaintextWarningDialog = true },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("📦 Export Plaintext JSON Backup", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Option B: Export Passphrase-Protected Backup Button
                FilledTonalButton(
                    onClick = { showPassphraseExportDialog = true },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("🔐 Export Passphrase-Encrypted Backup", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Restore Backup Button
                OutlinedButton(
                    onClick = { showRestoreDialog = true },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("📥 Restore Backup from JSON", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Clear Chat History Button
                TextButton(
                    onClick = { showClearChatDialog = true },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFFEF4444))
                ) {
                    Text("🗑️ Reset Chat History", fontSize = 12.sp)
                }
            }
        }

        // Section: Text Recognition (OCR) & Offline Language Packs
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_ocr_engine_card"),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "📷 ${stringResource(R.string.ocr_engine_section_title)}",
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )

                OcrEngineSelectorRow(
                    selectedMode = ocrEngineMode,
                    onOpenPicker = { showOcrEngineSheet = true },
                    onOpenInfo = { showOcrEngineInfoDialog = true },
                    rowTestTag = "settings_ocr_engine_selector_row",
                    infoTestTag = "settings_ocr_engine_info_button"
                )

                OcrLanguageDataList(
                    languagePacks = ocrLanguagePacks,
                    onDownloadPack = { pack -> viewModel.downloadOcrLanguagePack(pack) },
                    onDeletePack = { pack -> viewModel.deleteOcrLanguagePack(pack) },
                    tagPrefix = "settings_ocr_pack"
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.voice_speaker_labels_title),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.voice_speaker_labels_subtitle),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = speakerLabelsEnabled,
                        onCheckedChange = { viewModel.setSpeakerLabelsEnabled(it) },
                        modifier = Modifier.testTag("settings_speaker_labels_switch")
                    )
                }
            }
        }

        // Section: Gemini Natural Speech TTS Pronunciation
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_tts_voice_card"),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "🔊 ${stringResource(R.string.tts_section_title)}",
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.tts_enable_title),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.tts_enable_subtitle),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = geminiTtsEnabled,
                        onCheckedChange = { viewModel.setGeminiTtsEnabled(it) },
                        modifier = Modifier.testTag("settings_gemini_tts_switch")
                    )
                }

                Text(
                    text = stringResource(R.string.tts_voice_preset_label),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TtsVoicePreset.entries.forEach { preset ->
                        FilterChip(
                            selected = ttsVoicePreset == preset,
                            onClick = { viewModel.updateTtsVoicePreset(preset) },
                            label = {
                                Text(
                                    text = "${preset.displayLabel} • ${preset.toneDescription}",
                                    fontSize = 11.sp
                                )
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("settings_tts_voice_${preset.voiceName}"),
                            shape = RoundedCornerShape(10.dp)
                        )
                    }
                }

                val isPreviewActive = ttsPlayingKey == stringResource(R.string.tts_preview_sample_text).trim()
                FilledTonalButton(
                    onClick = { viewModel.previewTtsVoice(context, ttsVoicePreset) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("settings_tts_preview_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    if (ttsSynthesizing && isPreviewActive) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(
                        text = if (isPreviewActive && !ttsSynthesizing) {
                            "⏹️ ${stringResource(R.string.tts_stop_cd)}"
                        } else {
                            "🔊 ${stringResource(R.string.tts_preview_voice_button)} (${ttsVoicePreset.displayLabel})"
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // Section: Home Screen Shortcuts
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_home_shortcuts_card"),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "📌 ${stringResource(R.string.shortcuts_card_title)}",
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.shortcuts_card_subtitle),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.shortcut_ocr_long_label),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.shortcut_ocr_description),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = { requestPinShortcutWithFeedback(context, AppShortcutTarget.OCR) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("settings_pin_ocr_shortcut_button")
                    ) {
                        Text(stringResource(R.string.shortcut_pin_button), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.shortcut_voice_long_label),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.shortcut_voice_description),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = { requestPinShortcutWithFeedback(context, AppShortcutTarget.VOICE) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("settings_pin_voice_shortcut_button")
                    ) {
                        Text(stringResource(R.string.shortcut_pin_button), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Section: About App
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_about_card"),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = stringResource(R.string.app_name),
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    modifier = Modifier.testTag("settings_app_name")
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.developed_by_htg),
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("settings_developed_by_htg")
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text("Version ${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE}) • Android M3 • Cloud Sync & BYOK", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(modifier = Modifier.height(4.dp))
                Text("Designed for Ethiopian language research, Ge'ez transcription, and digital study preservation.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    if (showOcrEngineSheet) {
        OcrEnginePickerBottomSheet(
            selectedMode = ocrEngineMode,
            languagePacks = ocrLanguagePacks,
            onSelectMode = { chosen ->
                viewModel.updateOcrEngineMode(chosen)
                showOcrEngineSheet = false
            },
            onDownloadPack = { pack -> viewModel.downloadOcrLanguagePack(pack) },
            onDeletePack = { pack -> viewModel.deleteOcrLanguagePack(pack) },
            onDismiss = { showOcrEngineSheet = false }
        )
    }

    if (showOcrEngineInfoDialog) {
        OcrEngineInfoDialog(onDismiss = { showOcrEngineInfoDialog = false })
    }

    // Plaintext Export Security Warning Dialog
    if (showPlaintextWarningDialog) {
        AlertDialog(
            onDismissRequest = { showPlaintextWarningDialog = false },
            title = { Text("⚠️ Security Warning: Plaintext Export", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color(0xFFEF4444)) },
            text = {
                Text(
                    "Your study notes will be exported in unencrypted JSON without hardware AES-GCM protection. Anyone with access to the exported file or device storage can view your study transcripts and notes.\n\nFor protected export, choose 'Export Passphrase-Encrypted Backup'.\n\nDo you want to proceed with unencrypted plaintext export?",
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showPlaintextWarningDialog = false
                        val path = viewModel.exportBackupToJson(context, passphrase = null)
                        if (path != null) {
                            val file = java.io.File(path)
                            val uri = androidx.core.content.FileProvider.getUriForFile(
                                context,
                                "${context.packageName}.provider",
                                file
                            )
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "application/json"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(intent, "Share Study Notes Plaintext Backup"))
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444))
                ) {
                    Text("Proceed with Plaintext")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPlaintextWarningDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Passphrase Export Dialog
    if (showPassphraseExportDialog) {
        AlertDialog(
            onDismissRequest = { showPassphraseExportDialog = false },
            title = { Text("Export Encrypted Backup", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text("Enter a secure passphrase to encrypt your backup with AES-256-GCM and PBKDF2 (600,000 iterations):", fontSize = 12.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = exportPassphrase,
                        onValueChange = { exportPassphrase = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Enter passphrase...", fontSize = 12.sp) },
                        shape = RoundedCornerShape(10.dp),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (exportPassphrase.isNotBlank()) {
                            val path = viewModel.exportBackupToJson(context, passphrase = exportPassphrase)
                            showPassphraseExportDialog = false
                            exportPassphrase = ""
                            if (path != null) {
                                val file = java.io.File(path)
                                val uri = androidx.core.content.FileProvider.getUriForFile(
                                    context,
                                    "${context.packageName}.provider",
                                    file
                                )
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "application/json"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(intent, "Share Encrypted Backup"))
                            }
                        }
                    }
                ) {
                    Text("Encrypt & Export")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPassphraseExportDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Restore Backup Dialog (Documents Merge Deduplication & Format Validation)
    if (showRestoreDialog) {
        AlertDialog(
            onDismissRequest = { showRestoreDialog = false },
            title = { Text("Restore Study Notes Backup", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text("Merge Behavior:", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Text("• Deduplication: Identical notes already in your library are safely skipped.\n• Fresh IDs: Generated to avoid primary key conflicts.\n• Validation: Malformed JSON or corrupted files are strictly rejected.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = restoreInputJson,
                        onValueChange = { restoreInputJson = it },
                        modifier = Modifier.fillMaxWidth().height(120.dp),
                        placeholder = { Text("[{\"title\":\"...\", \"amharicText\":\"...\"}] or encrypted payload", fontSize = 11.sp) },
                        shape = RoundedCornerShape(10.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = restorePassphrase,
                        onValueChange = { restorePassphrase = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Passphrase (leave blank if plaintext backup)", fontSize = 11.sp) },
                        shape = RoundedCornerShape(10.dp),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (restoreInputJson.isNotBlank()) {
                            val pass = if (restorePassphrase.isBlank()) null else restorePassphrase
                            val result = viewModel.restoreBackupFromJson(restoreInputJson, pass)
                            if (result) {
                                showRestoreDialog = false
                                restoreInputJson = ""
                                restorePassphrase = ""
                            }
                        }
                    }
                ) {
                    Text("Restore")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRestoreDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Clear Chat Confirmation Dialog
    if (showClearChatDialog) {
        AlertDialog(
            onDismissRequest = { showClearChatDialog = false },
            title = { Text("Reset Chat History?", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = { Text("Are you sure you want to clear all dialogue messages with Tutor AI? This cannot be undone.", fontSize = 13.sp) },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.clearAllChatMessages()
                        showClearChatDialog = false
                        Toast.makeText(context, "Chat history cleared", Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444))
                ) {
                    Text("Clear All")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearChatDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
fun SecurityStatusRow(label: String, status: String, detail: String, isSecure: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(status, fontSize = 12.sp, color = if (isSecure) Color(0xFF10B981) else Color(0xFFF59E0B), fontWeight = FontWeight.Bold)
            Text(detail, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(if (isSecure) "🔒" else "⚠️", fontSize = 18.sp)
    }
}
