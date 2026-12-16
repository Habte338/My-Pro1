package com.example

import android.app.Application
import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.AppDatabase
import com.example.ui.ReviewWorkspaceScreen
import com.example.ui.SettingsWorkspaceScreen
import com.example.ui.WorkspaceViewModel
import com.example.ui.theme.MyApplicationTheme
import com.example.utils.ByokKeyManager
import com.example.utils.ByokProvider
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class ComposeUiTabsTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var app: Application
    private lateinit var viewModel: WorkspaceViewModel

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext()
        ByokKeyManager(app).clearAllKeys()
        kotlinx.coroutines.runBlocking {
            WorkspaceViewModel.clearPreferences(app)
        }
        viewModel = WorkspaceViewModel(app)
    }

    // 1. Workspace (Transcribe tab) with User Interaction — kept voice on device & strictly on-demand translation
    @Test
    fun testWorkspaceTranscribeTabInteraction() {
        composeTestRule.setContent {
            MyApplicationTheme {
                MainAppScreen(viewModel = viewModel)
            }
        }
        composeTestRule.onNodeWithText("Voice").assertExists()
        composeTestRule.onNodeWithTag("nav_tab_voice").assertExists()
        composeTestRule.onNodeWithTag("nav_tab_tutor").assertExists()
        composeTestRule.onNodeWithTag("nav_tab_library").assertExists()
        composeTestRule.onNodeWithTag("nav_tab_ocr").assertExists()
        composeTestRule.onNodeWithTag("nav_tab_review").assertExists()
        composeTestRule.onNodeWithTag("nav_tab_settings").assertExists()
        composeTestRule.onNodeWithText("Abyssinia Study").assertExists()

        // Interaction 1: Tap "Preload Demo" -> keeps voice file on device and does NOT auto-translate
        composeTestRule.onNodeWithText("💾 Preload Demo").performScrollTo().assertExists().performClick()
        composeTestRule.waitUntil(timeoutMillis = 3000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            viewModel.activeTranscriptionText.value.isNotBlank() && viewModel.activeAudioFilePath.value != null
        }
        val demoVoicePath = viewModel.activeAudioFilePath.value!!
        assertTrue("Preload demo must populate active transcription", viewModel.activeTranscriptionText.value.isNotBlank())
        assertTrue(
            "Kept voice must live in persistent voice_recordings directory",
            demoVoicePath.contains("voice_recordings")
        )
        assertEquals("Translation must remain empty until user clicks Translate", "", viewModel.activeTranslationText.value)
        assertEquals("Voice preload must NOT write into OCR box", "", viewModel.ocrExtractedText.value)

        // Verify Kept on Device Play, Download & Delete buttons appear
        composeTestRule.onNodeWithTag("kept_voice_card").performScrollTo().assertExists()
        composeTestRule.onNodeWithTag("play_active_voice_button").assertExists()
        composeTestRule.onNodeWithTag("download_active_voice_button").assertExists()
        composeTestRule.onNodeWithTag("delete_active_voice_button").assertExists()

        // Interaction 2: Tap Transcribe in offline mode -> STILL does not auto-translate
        viewModel.toggleOfflineMode()
        composeTestRule.onNodeWithTag("transcribe_button").performScrollTo().assertIsEnabled().performClick()
        composeTestRule.waitForIdle()
        assertEquals("Transcribe must not auto-translate", "", viewModel.activeTranslationText.value)

        // Interaction 3: Click Translate button -> populates translation ONLY on user click
        composeTestRule.onNodeWithTag("translate_button").performScrollTo().assertIsEnabled().performClick()
        composeTestRule.waitUntil(timeoutMillis = 3000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(25)
            viewModel.activeTranslationText.value.isNotBlank()
        }
        assertTrue("Translation must populate after clicking Translate", viewModel.activeTranslationText.value.isNotBlank())

        // Interaction 4: Click Delete on kept voice -> deletes file from disk and hides kept_voice_card
        composeTestRule.onNodeWithTag("delete_active_voice_button").performScrollTo().assertIsEnabled().performClick()
        composeTestRule.waitUntil(timeoutMillis = 3000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(25)
            viewModel.activeAudioFilePath.value == null && !java.io.File(demoVoicePath).exists()
        }
        assertNull("Active voice path must clear after delete", viewModel.activeAudioFilePath.value)
        assertFalse("Deleted voice file must be removed from disk", java.io.File(demoVoicePath).exists())
        composeTestRule.onNodeWithTag("kept_voice_card").assertDoesNotExist()
    }

    // 2. Tutor AI tab with User Interaction
    @Test
    fun testTutorAiTabNavigationAndInteraction() {
        composeTestRule.setContent {
            MyApplicationTheme {
                MainAppScreen(viewModel = viewModel)
            }
        }
        composeTestRule.onNodeWithText("Tutor AI").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Tutor AI").assertExists()

        // Interaction: Type into chat_input field
        composeTestRule.onNodeWithTag("chat_input").performTextInput("ሰላም ፣ እንዴት ነዎት?")
        composeTestRule.waitForIdle()
        assertEquals("ሰላም ፣ እንዴት ነዎት?", viewModel.chatInputText.value)
    }

    @Test
    fun testChatScreenDisplaysStreamingBubbleAndStopButton() {
        var stopClicked = false
        val sampleMessages = listOf(
            com.example.data.db.ChatMessage(id = 1, role = "user", text = "ሰላም", timestamp = 100L)
        )
        composeTestRule.setContent {
            MyApplicationTheme {
                com.example.ui.ChatScreen(
                    viewModel = viewModel,
                    chatMessages = sampleMessages,
                    chatInput = "",
                    chatLoading = true,
                    streamingReply = "Selam means peace",
                    onStopGeneration = { stopClicked = true }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("chat_streaming_bubble").assertExists()
        composeTestRule.onNodeWithText("Selam means peace").assertExists()
        composeTestRule.onNodeWithTag("chat_stop_button").assertExists().performClick()
        assertTrue("Clicking Stop button must invoke onStopGeneration", stopClicked)
    }

    @Test
    fun testChatScreenDisplaysErrorCardWithRetryAndInvokesCallback() {
        var retryClicked = false
        val sampleMessages = listOf(
            com.example.data.db.ChatMessage(id = 1, role = "user", text = "hi", timestamp = 100L)
        )
        composeTestRule.setContent {
            MyApplicationTheme {
                com.example.ui.ChatScreen(
                    viewModel = viewModel,
                    chatMessages = sampleMessages,
                    chatInput = "",
                    chatLoading = false,
                    streamingReply = null,
                    chatError = com.example.ui.ChatErrorState(
                        failedMessage = "hi",
                        errorMessage = "This model is currently experiencing high demand."
                    ),
                    onRetryChat = { retryClicked = true }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("chat_error_card").assertExists()
        composeTestRule.onNodeWithText("This model is currently experiencing high demand.").assertExists()
        composeTestRule.onNodeWithTag("chat_retry_button").assertExists().performClick()
        assertTrue("Clicking Retry button must invoke onRetryChat", retryClicked)
    }

    // 3. Library (History tab) with User Interaction
    @Test
    fun testLibraryTabNavigationAndInteraction() {
        // Save a study note first via Workspace flow
        viewModel.restoreBackupFromJson("""[{"title":"BYOK Library Test","amharicText":"ሰላም","englishTranslation":"Peace","durationSeconds":5,"timestamp":1700000001}]""")
        composeTestRule.setContent {
            MyApplicationTheme {
                MainAppScreen(viewModel = viewModel)
            }
        }
        composeTestRule.onNodeWithText("Library").performClick()
        composeTestRule.waitUntil(timeoutMillis = 3000) {
            viewModel.transcriptionsList.value.isNotEmpty()
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("📚 Stored Study Sessions").assertExists()
        composeTestRule.onNodeWithTag("library_lazy_list").performScrollToNode(hasText("BYOK Library Test"))
        composeTestRule.onNodeWithText("BYOK Library Test").assertExists()

        // Interaction: Tap "Copy All" button on stored note card
        composeTestRule.onNodeWithText("📋 Copy All").performClick()
        composeTestRule.waitForIdle()
    }

    // 4. OCR tab with User Interaction — Scan extracts script ONLY into isolated OCR box, Translate runs ONLY on click
    @Test
    fun testOcrTabNavigationAndInteraction() {
        val packManager = com.example.ocr.OcrLanguagePackManager(app, minValidBytes = 1L)
        val amhPack = packManager.getPackFile(com.example.ocr.OcrLanguagePack.AMHARIC).apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(1, 2, 3, 4))
        }
        val fakeLocalRunner = object : com.example.ocr.LocalOcrRunner {
            override suspend fun recognizeWithTesseract(imageFile: java.io.File, dataPath: String, languages: String): String {
                return "ሰላም ጤና ይስጥልኝ! የኦፍላይን ጽሑፍ ።"
            }
            override suspend fun recognizeWithMlKit(imageFile: java.io.File): String = "Hello Offline"
        }
        viewModel.setOcrOfflineProvidersForTesting(packManager, fakeLocalRunner)
        viewModel.setOfflineMode(true)
        // Seed distinct text in Voice Transcription box to prove OCR never overwrites Voice box
        viewModel.updateActiveTranscriptionText("VOICE_ONLY_SENTINEL")
        viewModel.updateActiveTranslationText("VOICE_TRANSLATION_SENTINEL")

        try {
            composeTestRule.setContent {
                MyApplicationTheme {
                    MainAppScreen(viewModel = viewModel)
                }
            }
            composeTestRule.onNodeWithText("OCR").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("OCR").assertExists()

            // Interaction 1: Tap "Sample Doc" button (loads off UI thread)
            composeTestRule.onNodeWithTag("ocr_sample_doc_button").performScrollTo().assertIsEnabled().performClick()
            composeTestRule.waitUntil(timeoutMillis = 5_000) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                Thread.sleep(25)
                viewModel.selectedOcrImageUri.value != null ||
                    (viewModel.statusMessage.value?.startsWith("Error") == true)
            }
            assertNotNull(
                "Sample Doc interaction must select an image URI (status=${viewModel.statusMessage.value})",
                viewModel.selectedOcrImageUri.value
            )

            // Allow async previewBitmap decode to complete so card height settles before scrolling to Scan button
            Thread.sleep(100)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            composeTestRule.waitForIdle()

            // Interaction 2: Tap Scan Document -> populates isolated ocrExtractedText via offline fallback ONLY
            composeTestRule.onNodeWithTag("ocr_scan_button").performScrollTo().assertIsEnabled().performClick()
            composeTestRule.waitUntil(timeoutMillis = 10_000) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                Thread.sleep(25)
                !viewModel.ocrLoading.value && (
                    viewModel.ocrExtractedText.value.isNotBlank() ||
                        viewModel.ocrProcessingStats.value?.startsWith("Failed") == true
                    )
            }
            assertTrue(
                "Expected offline Amharic OCR text (text='${viewModel.ocrExtractedText.value}', stats='${viewModel.ocrProcessingStats.value}', status='${viewModel.statusMessage.value}', toast='${org.robolectric.shadows.ShadowToast.getTextOfLatestToast()}')",
                viewModel.ocrExtractedText.value.contains("ሰላም")
            )
            assertEquals("OCR scan must NOT auto-translate", "", viewModel.ocrTranslationText.value)
            assertEquals("OCR must NEVER overwrite Voice transcription box", "VOICE_ONLY_SENTINEL", viewModel.activeTranscriptionText.value)
            assertEquals("OCR must NEVER overwrite Voice translation box", "VOICE_TRANSLATION_SENTINEL", viewModel.activeTranslationText.value)
            composeTestRule.onNodeWithTag("ocr_rescan_change_engine_button").performScrollTo().assertExists()

            // Interaction 3: Click Translate Script -> populates isolated ocrTranslationText ONLY on user demand
            composeTestRule.onNodeWithTag("ocr_translate_button").performScrollTo().assertIsEnabled().performClick()
            composeTestRule.waitUntil(timeoutMillis = 10_000) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                Thread.sleep(25)
                viewModel.ocrTranslationText.value.isNotBlank()
            }
            assertTrue(viewModel.ocrTranslationText.value.isNotBlank())
            assertEquals("OCR translate must NOT overwrite Voice translation box", "VOICE_TRANSLATION_SENTINEL", viewModel.activeTranslationText.value)
        } finally {
            amhPack.delete()
        }
    }

    // 5. Review Screen with Multiple User Interactions (Fidel tap, Flashcard mastery toggle, Quiz submit)
    @Test
    fun testReviewScreenDirectRenderAndSubTabsInteraction() {
        composeTestRule.setContent {
            MyApplicationTheme {
                ReviewWorkspaceScreen(viewModel = viewModel)
            }
        }
        // Verify exact Fidel matrix count header (33 series x 7 orders = 231 glyphs)
        composeTestRule.onNodeWithText("ፊደል (Ge'ez Abugida Matrix) — 33 Series × 7 Orders (231 Glyphs)").assertExists()

        // Interaction 1: Tap a glyph in Fidel Matrix to show etymology badge
        composeTestRule.onNodeWithTag("fidel_glyph_ሀ").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("fidel_etymology_badge").assertExists()
        composeTestRule.onNodeWithText("✓ Classical Ge'ez Root (Cited: Leslau 1995; Dillmann 1899)").assertExists()

        // Interaction 2: Switch to Flashcards and mark mastered in Room
        composeTestRule.onNodeWithText("🃏 Flashcards").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Card 1 of 10").assertExists()
        composeTestRule.onNodeWithTag("flashcard_mastered_button").assertHasClickAction().performClick()
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(25)
            viewModel.flashcardMasteryMap.value[1] == true
        }
        composeTestRule.waitForIdle()
        assertTrue("Card 1 mastery must persist in ViewModel, got: ${viewModel.flashcardMasteryMap.value}", viewModel.flashcardMasteryMap.value[1] == true)
        composeTestRule.onNodeWithText("✓ MASTERED (IN ROOM)").assertExists()

        // Interaction 3: Switch to Practice Quiz, answer, and advance
        composeTestRule.onNodeWithText("🎯 Practice Quiz").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Question 1 of 5").assertExists()
        composeTestRule.onNodeWithTag("quiz_option_1").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("quiz_next_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Question 2 of 5").assertExists()
    }

    // 6. Settings Screen via Bottom Nav with Password-Masked BYOK Form, Save & Encrypt Trigger, and Plaintext Warning
    @Test
    fun testSettingsScreenDirectRenderAndByokInteractions() {
        composeTestRule.setContent {
            MyApplicationTheme {
                MainAppScreen(viewModel = viewModel)
            }
        }
        composeTestRule.onNodeWithText("Settings").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Security & Keystore Status").assertExists()
        composeTestRule.onNodeWithText("Built-in Gemini AI Active (Firebase AI Logic)").assertExists()
        composeTestRule.onNodeWithText("Bring Your Own Key (BYOK)").assertExists()

        // Interaction 1: Save & Encrypt button is disabled while API Key field is blank
        composeTestRule.onNodeWithTag("byok_add_button").performScrollTo().assertIsNotEnabled()

        // Interaction 2: Verify API key field is password-masked by default and toggle visibility works
        composeTestRule.onNodeWithTag("byok_api_key_input")
            .assert(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Password))
        composeTestRule.onNodeWithTag("byok_toggle_visibility_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("byok_api_key_input")
            .assert(androidx.compose.ui.test.SemanticsMatcher.keyNotDefined(androidx.compose.ui.semantics.SemanticsProperties.Password))
        composeTestRule.onNodeWithTag("byok_toggle_visibility_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("byok_api_key_input")
            .assert(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Password))

        // Interaction 3: Switch provider chip to OpenAI and back to Gemini
        composeTestRule.onNodeWithTag("byok_provider_openai").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("byok_provider_gemini").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // Interaction 4: Enter Nickname, API Key, and Model -> Save & Encrypt Key triggers AES-GCM encryption
        composeTestRule.onNodeWithTag("byok_nickname_input").performScrollTo().performTextInput("Personal Study Key")
        composeTestRule.onNodeWithTag("byok_api_key_input").performScrollTo().performTextInput("test-key-12345678")
        composeTestRule.onNodeWithTag("byok_model_input").performScrollTo().performTextInput("gemini-3.5-flash")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("byok_add_button").performScrollTo().assertIsEnabled().performClick()

        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
            viewModel.byokKeys.value.isNotEmpty() || viewModel.byokFeedbackMessage.value != null
        }
        composeTestRule.waitForIdle()
        assertEquals(
            "Expected successful encryption feedback, got: ${viewModel.byokFeedbackMessage.value}",
            true,
            viewModel.byokFeedbackMessage.value?.first
        )
        assertTrue("Expected saved BYOK key after clicking Save & Encrypt", viewModel.byokKeys.value.isNotEmpty())

        // Verify UI updates with masked key and encrypted feedback, never showing full secret
        composeTestRule.onNodeWithTag("byok_feedback_banner").performScrollTo().assertExists()
        composeTestRule.onNodeWithText("Active: Google Gemini (••••5678)").performScrollTo().assertExists()
        composeTestRule.onNodeWithText("Personal Study Key").performScrollTo().assertExists()

        val prefs = app.getSharedPreferences("byok_secure_prefs", Context.MODE_PRIVATE)
        val rawStored = prefs.getString("encrypted_byok_entries_v1", "") ?: ""
        assertTrue("Encrypted BYOK entry must contain AES-GCM prefix", rawStored.contains("[AES_GCM_V1]:"))
        assertFalse("Raw plaintext API key must never be saved to disk", rawStored.contains("test-key-12345678"))

        // Interaction 5: Delete saved key via UI button
        val savedId = viewModel.byokKeys.value.first().id
        composeTestRule.onNodeWithTag("byok_delete_button_$savedId").performScrollTo().performClick()
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
            viewModel.byokKeys.value.isEmpty()
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Built-in Gemini AI Active (Firebase AI Logic)").assertExists()

        // Interaction 6: Tap refresh security diagnostic
        composeTestRule.onNodeWithTag("refresh_security_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // Interaction 7: Plaintext export triggers security warning dialog before running
        composeTestRule.onNodeWithText("📦 Export Plaintext JSON Backup").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("⚠️ Security Warning: Plaintext Export").assertExists()
        composeTestRule.onNodeWithText("Cancel").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("⚠️ Security Warning: Plaintext Export").assertDoesNotExist()
    }

    // BYOK Secure Encrypted Storage, Masking, Never-Expose-Full-Key, and Deletion Test
    @Test
    fun testByokKeyManagerEncryptsMasksAndDeletesKeys() {
        val manager = ByokKeyManager(app)
        val rawSecret = "AIzaSyExampleSecretValue9876"

        val saved = manager.saveValidatedKey(
            provider = ByokProvider.GEMINI,
            rawApiKey = rawSecret,
            nickname = "Research Key",
            modelId = ""
        )

        // Masked preview shows only last 4 characters, never the full key
        assertEquals("••••9876", saved.maskedKey)
        assertEquals("gemini-3.5-flash", saved.modelId)
        assertTrue(saved.isActive)

        // Verify raw SharedPreferences file on disk never stores the plaintext secret
        val prefs = app.getSharedPreferences("byok_secure_prefs", Context.MODE_PRIVATE)
        val rawStored = prefs.getString("encrypted_byok_entries_v1", "") ?: ""
        assertFalse("Plaintext API key must never exist in SharedPreferences", rawStored.contains(rawSecret))
        assertTrue("Stored key must use AES-GCM prefix", rawStored.contains("[AES_GCM_V1]:"))

        // Verify runtime decryption recovers exact secret for header auth
        val decrypted = manager.getActiveDecryptedConfig()
        assertNotNull(decrypted)
        assertEquals(rawSecret, decrypted?.apiKey)

        // Verify deletion clears entry
        manager.deleteKey(saved.id)
        assertTrue(manager.entries.value.isEmpty())
        assertNull(manager.getActiveDecryptedConfig())
    }

    // CHECK (4): ViewModel Restore Validation and Rejection of Malformed Files
    @Test
    fun testRestoreValidationAndRejection() {
        val res1 = viewModel.restoreBackupFromJson("")
        assertFalse(res1)
        assertTrue(viewModel.statusMessage.value?.contains("Empty") == true)

        val res2 = viewModel.restoreBackupFromJson("invalid json string here")
        assertFalse(res2)
        assertTrue(viewModel.statusMessage.value?.contains("Malformed") == true)

        val res3 = viewModel.restoreBackupFromJson("[]")
        assertFalse(res3)
        assertTrue(viewModel.statusMessage.value?.contains("zero note records") == true)

        val res4 = viewModel.restoreBackupFromJson("[{\"invalid\":\"schema\"}]")
        assertFalse(res4)
        assertTrue(viewModel.statusMessage.value?.contains("missing required") == true)
    }

    // DATA MIGRATION: Test Room v1 -> v2 Migration SQL Execution
    @Test
    fun testRoomMigration1To2SqlExecution() {
        val helper = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory()
            .create(
                androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(app)
                    .name(null)
                    .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(1) {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            db.execSQL("CREATE TABLE `transcriptions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `amharicText` TEXT NOT NULL, `englishTranslation` TEXT NOT NULL, `durationSeconds` INTEGER NOT NULL, `filePath` TEXT, `timestamp` INTEGER NOT NULL)")
                            db.execSQL("CREATE TABLE `chat_messages` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `role` TEXT NOT NULL, `text` TEXT NOT NULL, `timestamp` INTEGER NOT NULL)")
                        }
                        override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                    })
                    .build()
            )
        val db = helper.writableDatabase
        AppDatabase.MIGRATION_1_2.migrate(db)

        val cursor = db.query("SELECT name FROM sqlite_master WHERE type='table' AND (name='flashcard_mastery' OR name='quiz_scores')")
        assertEquals("Both flashcard_mastery and quiz_scores tables must exist after MIGRATION_1_2", 2, cursor.count)
        cursor.close()
        db.close()
    }

    // DATA MIGRATION: Test Room v2 -> v3 Migration SQL Execution
    @Test
    fun testRoomMigration2To3SqlExecution() {
        val helper = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory()
            .create(
                androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(app)
                    .name(null)
                    .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(2) {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            db.execSQL("CREATE TABLE `transcriptions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `amharicText` TEXT NOT NULL, `englishTranslation` TEXT NOT NULL, `durationSeconds` INTEGER NOT NULL, `filePath` TEXT, `timestamp` INTEGER NOT NULL)")
                            db.execSQL("CREATE TABLE `chat_messages` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `role` TEXT NOT NULL, `text` TEXT NOT NULL, `timestamp` INTEGER NOT NULL)")
                            db.execSQL("CREATE TABLE `flashcard_mastery` (`cardId` INTEGER NOT NULL PRIMARY KEY, `isMastered` INTEGER NOT NULL, `lastUpdated` INTEGER NOT NULL)")
                            db.execSQL("CREATE TABLE `quiz_scores` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `score` INTEGER NOT NULL, `totalQuestions` INTEGER NOT NULL, `percentage` INTEGER NOT NULL, `timestamp` INTEGER NOT NULL)")
                        }
                        override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                    })
                    .build()
            )
        val db = helper.writableDatabase
        AppDatabase.MIGRATION_2_3.migrate(db)

        val cursor = db.query("SELECT name FROM sqlite_master WHERE type='table' AND name='voice_recordings'")
        assertEquals("voice_recordings table must exist after MIGRATION_2_3", 1, cursor.count)
        cursor.close()
        db.close()
    }

    @Test
    fun testViewModelRoomFlashcardAndQuizPersistence() {
        viewModel.toggleFlashcardMastery(1)
        viewModel.recordQuizResult(4, 5)
        val deadline = System.currentTimeMillis() + 5000
        while (System.currentTimeMillis() < deadline &&
            (viewModel.flashcardMasteryMap.value[1] != true || viewModel.allQuizScores.value.isEmpty())) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(25)
        }
        assertTrue("Room flashcard mastery must update ViewModel StateFlow, got: ${viewModel.flashcardMasteryMap.value}", viewModel.flashcardMasteryMap.value[1] == true)
        assertTrue("Room quiz scores must update ViewModel StateFlow, got: ${viewModel.allQuizScores.value}", viewModel.allQuizScores.value.isNotEmpty())
    }

    @Test
    fun testByokRepositoryRoutingAndValidation() = kotlinx.coroutines.runBlocking {
        val manager = ByokKeyManager(app)
        var capturedKey: String? = null
        var capturedProvider: ByokProvider? = null
        var capturedModel: String? = null

        val fakeNetworkClient = object : com.example.data.api.ByokNetworkClient {
            override suspend fun validateKey(
                provider: ByokProvider,
                apiKey: String,
                modelId: String
            ): com.example.data.api.KeyValidationResult {
                return if (apiKey == "valid-secret-key") {
                    com.example.data.api.KeyValidationResult.Valid
                } else {
                    com.example.data.api.KeyValidationResult.Invalid("Rejected test key")
                }
            }

            override suspend fun generateText(
                config: com.example.utils.DecryptedByokConfig,
                systemInstruction: String?,
                messages: List<Pair<String, String>>
            ): String {
                capturedKey = config.apiKey
                capturedProvider = config.provider
                capturedModel = config.modelId
                return "Mocked translation output"
            }

            override suspend fun performImageOcr(
                config: com.example.utils.DecryptedByokConfig,
                base64Image: String,
                mimeType: String,
                prompt: String
            ): String {
                capturedKey = config.apiKey
                capturedProvider = config.provider
                capturedModel = config.modelId
                return """{"originalLanguage":"Amharic","transcription":"ሰላም ጤና ይስጥልኝ"}"""
            }
        }

        var builtInCalls = 0
        val fakeBuiltInClient = object : com.example.ai.BuiltInGeminiAiClient {
            override suspend fun transcribeAudio(audioBytes: ByteArray, mimeType: String, prompt: String): String {
                builtInCalls++
                return """{"originalLanguage":"Amharic","transcription":"ሰላም"}"""
            }

            override suspend fun performImageOcr(imageBytes: ByteArray, mimeType: String, prompt: String): String {
                builtInCalls++
                return """{"originalLanguage":"Amharic","transcription":"ሰላም"}"""
            }

            override suspend fun generateText(
                systemInstruction: String?,
                messages: List<Pair<String, String>>,
                temperature: Float?
            ): String {
                builtInCalls++
                return "Built-in Firebase AI translation"
            }
        }

        val dao = MockDao()
        val repo = com.example.data.WorkspaceRepository(dao, manager, fakeNetworkClient, fakeBuiltInClient)

        // Without any saved BYOK key, calls must route through built-in Firebase AI Logic
        val builtInReply = repo.translateText("ሰላም")
        assertEquals("Built-in Firebase AI translation", builtInReply)
        assertEquals(1, builtInCalls)

        // Validation rejects invalid key
        val invalidRes = repo.validateByokKey(ByokProvider.GEMINI, "bad-key", "")
        assertTrue(invalidRes is com.example.data.api.KeyValidationResult.Invalid)

        // Real ByokProviderAdapter rejects blank key & missing OpenAI model
        val realAdapter = com.example.data.api.ByokProviderAdapter()
        assertTrue(realAdapter.validateKey(ByokProvider.GEMINI, "   ", "") is com.example.data.api.KeyValidationResult.Invalid)
        assertTrue(realAdapter.validateKey(ByokProvider.OPENAI, "sk-test", "") is com.example.data.api.KeyValidationResult.Invalid)

        // Valid key saved encrypted -> repository routes requests using decrypted key
        manager.saveValidatedKey(ByokProvider.OPENAI, "valid-secret-key", "My OpenAI", "gpt-test-model")
        val reply = repo.translateText("ሰላም")
        assertEquals("Mocked translation output", reply)
        assertEquals("valid-secret-key", capturedKey)
        assertEquals(ByokProvider.OPENAI, capturedProvider)
        assertEquals("gpt-test-model", capturedModel)

        // Multi-provider OCR returns script ONLY with empty translation (no auto-translation)
        val tmpImg = java.io.File.createTempFile("ocr_route_test", ".jpg").apply {
            writeBytes(byteArrayOf(1, 2, 3, 4))
            deleteOnExit()
        }
        val ocrRes = repo.performOcrOnImage(tmpImg)
        assertNull(ocrRes.error)
        assertEquals("Amharic", ocrRes.originalLanguage)
        assertEquals("ሰላም ጤና ይስጥልኝ", ocrRes.transcription)
        assertEquals("OCR repository result must not auto-translate", "", ocrRes.translation)
    }

    // Persistent Voice Recording Kept on Device, Library Search, and SAF Download Export Test
    @Test
    fun testKeptVoiceInLibrarySearchAndExport() {
        viewModel.simulateDemoRecording()
        composeTestRule.waitUntil(timeoutMillis = 3_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
            viewModel.activeAudioFilePath.value != null
        }
        val keptPath = viewModel.activeAudioFilePath.value!!
        assertTrue(java.io.File(keptPath).exists())

        // Save current session with kept voice file
        viewModel.saveCurrentSession("Kept Voice Note")
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(25)
            viewModel.transcriptionsList.value.any { it.filePath == keptPath }
        }
        val savedSession = viewModel.transcriptionsList.value.first { it.filePath == keptPath }

        // Test exportAudioFileToUri writes exact bytes to user destination URI
        val destFile = java.io.File(app.cacheDir, "downloaded_voice_copy.mp4")
        if (destFile.exists()) destFile.delete()
        viewModel.exportAudioFileToUri(app, keptPath, android.net.Uri.fromFile(destFile))
        composeTestRule.waitUntil(timeoutMillis = 3_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(25)
            destFile.exists() && destFile.length() == java.io.File(keptPath).length()
        }
        assertTrue("Exported audio file must match source size", destFile.length() == 2048L)

        // Render Library tab & verify Play/Download buttons and live Search filter
        composeTestRule.setContent {
            MyApplicationTheme {
                MainAppScreen(viewModel = viewModel)
            }
        }
        composeTestRule.onNodeWithText("Library").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("library_lazy_list")
            .performScrollToNode(hasTestTag("play_saved_voice_${savedSession.id}"))
        composeTestRule.onNodeWithTag("play_saved_voice_${savedSession.id}").assertExists()
        composeTestRule.onNodeWithTag("download_saved_voice_${savedSession.id}").assertExists()

        // Search filter hides non-matching items when query doesn't match
        composeTestRule.onNodeWithTag("library_lazy_list")
            .performScrollToNode(hasTestTag("library_search_input"))
        composeTestRule.onNodeWithTag("library_search_input").performTextInput("zzzz_no_match")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("🔍 No Matching Notes").assertExists()
    }

    // Dark Theme Persistence Across Recreated ViewModel (DataStore)
    @Test
    fun testDarkThemePersistsAcrossViewModelRestart() {
        try {
            composeTestRule.setContent {
                val isDark by viewModel.isDarkMode.collectAsState()
                MyApplicationTheme(darkTheme = isDark) {
                    MainAppScreen(viewModel = viewModel)
                }
            }
            composeTestRule.onNodeWithTag("nav_tab_settings").performClick()
            composeTestRule.waitForIdle()

            // Ensure starting from false, then toggle dark mode ON via Settings UI switch
            if (viewModel.isDarkMode.value) {
                composeTestRule.onNodeWithTag("settings_dark_mode_switch").performScrollTo().performClick()
                composeTestRule.waitForIdle()
            }
            composeTestRule.onNodeWithTag("settings_dark_mode_switch").performScrollTo().performClick()
            composeTestRule.waitUntil(timeoutMillis = 3_000) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                viewModel.isDarkMode.value
            }
            // Allow DataStore IO write to flush, then instantiate a fresh ViewModel simulating app restart
            Thread.sleep(250)
            val restartedVm = WorkspaceViewModel(app)
            composeTestRule.waitUntil(timeoutMillis = 3_000) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                Thread.sleep(25)
                restartedVm.isDarkMode.value
            }
            assertTrue("Dark theme must restore as true after restarting ViewModel", restartedVm.isDarkMode.value)
        } finally {
            // Reset back to light mode so subsequent tests start cleanly
            if (viewModel.isDarkMode.value) {
                viewModel.toggleDarkMode()
                Thread.sleep(150)
            }
        }
    }

    // Library Saved Voices Sub-Tab: Naming/Renaming, Transcribe Anytime & Deleting Voice Files
    @Test
    fun testLibrarySavedVoicesRenameTranscribeAndDelete() {
        viewModel.toggleOfflineMode()
        viewModel.updateActiveAudioDisplayName("Morning Amharic Practice")
        viewModel.simulateDemoRecording()

        composeTestRule.waitUntil(timeoutMillis = 3_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(25)
            viewModel.voiceRecordingsList.value.any { it.name == "Morning Amharic Practice" }
        }
        val voice = viewModel.voiceRecordingsList.value.first { it.name == "Morning Amharic Practice" }
        assertTrue("Voice file must exist on disk", java.io.File(voice.filePath).exists())

        composeTestRule.setContent {
            MyApplicationTheme {
                MainAppScreen(viewModel = viewModel)
            }
        }

        // Switch to Library -> Saved Voices sub-tab
        composeTestRule.onNodeWithTag("nav_tab_library").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("library_voices_tab").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("voice_card_${voice.id}").assertExists()
        composeTestRule.onNodeWithText("Morning Amharic Practice").assertExists()

        // Rename voice via Library dialog
        composeTestRule.onNodeWithTag("rename_voice_button_${voice.id}").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("rename_voice_input").performTextReplacement("Updated Greeting Clip")
        composeTestRule.onNodeWithTag("confirm_rename_voice_button").performClick()
        composeTestRule.waitUntil(timeoutMillis = 3_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(25)
            viewModel.voiceRecordingsList.value.any { it.id == voice.id && it.name == "Updated Greeting Clip" }
        }
        composeTestRule.onNodeWithText("Updated Greeting Clip").assertExists()

        // Tap Transcribe Anytime -> clears old text, loads this clip into Voice tab, and transcribes
        viewModel.updateActiveTranscriptionText("")
        composeTestRule.onNodeWithTag("library_lazy_list")
            .performScrollToNode(hasTestTag("transcribe_library_voice_${voice.id}"))
        composeTestRule.onNodeWithTag("transcribe_library_voice_${voice.id}").performClick()
        composeTestRule.waitUntil(timeoutMillis = 3_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(25)
            viewModel.activeTranscriptionText.value.isNotBlank()
        }
        composeTestRule.onNodeWithTag("voice_transcription_text_field").performScrollTo().assertExists()

        // Return to Library -> Saved Voices and Delete the saved voice clip
        composeTestRule.onNodeWithTag("nav_tab_library").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("library_voices_tab").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("library_lazy_list")
            .performScrollToNode(hasTestTag("delete_voice_button_${voice.id}"))
        composeTestRule.onNodeWithTag("delete_voice_button_${voice.id}").performClick()
        composeTestRule.waitUntil(timeoutMillis = 3_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(25)
            viewModel.voiceRecordingsList.value.none { it.id == voice.id } && !java.io.File(voice.filePath).exists()
        }
        assertFalse("Deleted voice file must be removed from disk", java.io.File(voice.filePath).exists())
        composeTestRule.onNodeWithTag("voice_card_${voice.id}").assertDoesNotExist()
    }

    // 7. Auth Screen & AppContent Auth Gate + Settings Cloud Sync / Sign Out UI Interaction Tests
    @Test
    fun testAppContentAuthGateShowsAuthScreenThenWorkspaceOnSignInAndSignOut() {
        val authFlow = kotlinx.coroutines.flow.MutableStateFlow<com.example.auth.AuthenticatedUser?>(null)
        var signInClicks = 0
        var signOutCalled = false

        composeTestRule.setContent {
            AppContent(
                authUserFlow = authFlow,
                initialAuthUser = null,
                attemptSilentSignInOnLaunch = false,
                onCustomSignInClick = {
                    signInClicks++
                    authFlow.value = com.example.auth.AuthenticatedUser(
                        uid = "uid_test_alice",
                        email = "alice@example.com",
                        displayName = "Alice"
                    )
                },
                injectedViewModel = viewModel,
                onCustomSignOut = {
                    signOutCalled = true
                    authFlow.value = null
                }
            )
        }

        // Unauthenticated gate renders AuthScreen with Sign in with Google button
        composeTestRule.onNodeWithTag("google_sign_in_button").performScrollTo().assertExists().performClick()
        composeTestRule.waitForIdle()
        assertEquals("Clicking Sign in with Google must invoke sign-in callback", 1, signInClicks)

        // Signed-in state transitions to MainAppScreen
        composeTestRule.onNodeWithTag("nav_tab_settings").assertExists().performClick()
        composeTestRule.waitForIdle()

        // Account Sync & Wireless Updates card exists and Sync Now + Sign Out buttons work
        composeTestRule.onNodeWithTag("account_sync_card").performScrollTo().assertExists()
        composeTestRule.onNodeWithTag("settings_sync_now_button").performScrollTo().assertExists().performClick()
        composeTestRule.waitForIdle()
        val toastText = org.robolectric.shadows.ShadowToast.getTextOfLatestToast() ?: ""
        assertTrue(
            "Clicking Sync Now must emit informative toast or status message (toast='$toastText', status='${viewModel.statusMessage.value}')",
            toastText.contains("Sign in with Google", ignoreCase = true) ||
                toastText.contains("Syncing", ignoreCase = true) ||
                viewModel.statusMessage.value?.contains("Sign in with Google", ignoreCase = true) == true
        )

        composeTestRule.onNodeWithTag("settings_sign_out_button").performScrollTo().assertExists().performClick()
        composeTestRule.waitForIdle()
        assertTrue("Sign Out button must trigger sign-out callback", signOutCalled)
        composeTestRule.onNodeWithTag("google_sign_in_button").assertExists()
    }

    // 8. DATA MIGRATION: Room v3 -> v4 MigrationTestHelper schema & row-preservation test
    @Test
    fun testRoomMigration3To4WithMigrationTestHelper() {
        val dbName = "migration_v3_v4_test.db"
        val helper = androidx.room.testing.MigrationTestHelper(
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation(),
            AppDatabase::class.java
        )
        helper.createDatabase(dbName, 3).apply {
            execSQL("INSERT INTO `transcriptions` (`id`, `title`, `amharicText`, `englishTranslation`, `durationSeconds`, `filePath`, `timestamp`) VALUES (1, 'Legacy Note', 'ሰላም', 'Peace', 7, NULL, 1700000123)")
            execSQL("INSERT INTO `chat_messages` (`id`, `role`, `text`, `timestamp`) VALUES (1, 'user', 'How do I say thank you?', 1700000200)")
            execSQL("INSERT INTO `flashcard_mastery` (`cardId`, `isMastered`, `lastUpdated`) VALUES (3, 1, 1700000300)")
            execSQL("INSERT INTO `quiz_scores` (`id`, `score`, `totalQuestions`, `percentage`, `timestamp`) VALUES (1, 4, 5, 80, 1700000400)")
            execSQL("INSERT INTO `voice_recordings` (`id`, `name`, `filePath`, `durationSeconds`, `sizeBytes`, `createdAt`) VALUES (1, 'Practice 1', '/tmp/p1.mp4', 12, 4096, 1700000500)")
            close()
        }

        val migratedDb = helper.runMigrationsAndValidate(dbName, 4, true, AppDatabase.MIGRATION_3_4)

        migratedDb.query("SELECT title, amharicText, updatedAt, isDeleted, cloudId, ownerUid FROM transcriptions WHERE id = 1").use { c ->
            assertTrue("Legacy transcription row must survive MIGRATION_3_4", c.moveToFirst())
            assertEquals("Legacy Note", c.getString(0))
            assertEquals("ሰላም", c.getString(1))
            assertEquals(1700000123L, c.getLong(2))
            assertEquals(0, c.getInt(3))
            assertEquals("", c.getString(4))
            assertEquals("", c.getString(5))
        }

        migratedDb.query("SELECT name, updatedAt, isDeleted FROM voice_recordings WHERE id = 1").use { c ->
            assertTrue("Voice recording row must survive MIGRATION_3_4", c.moveToFirst())
            assertEquals("Practice 1", c.getString(0))
            assertEquals(1700000500L, c.getLong(1))
            assertEquals(0, c.getInt(2))
        }
        migratedDb.close()
    }

    // 9. IN-APP UPDATE BANNER: Remote Config prompt shows Update button, launches URL, and dismisses cleanly
    @Test
    fun testUpdateBannerShowsOnHigherRemoteVersionOpensUrlAndDismisses() {
        val authFlow = kotlinx.coroutines.flow.MutableStateFlow(
            com.example.auth.AuthenticatedUser(
                uid = "uid_update_tester",
                email = "etguy57@gmail.com",
                displayName = "Tester"
            )
        )
        var openedUrl: String? = null
        val testerUrl = "https://appdistribution.firebase.dev/i/test123"

        composeTestRule.setContent {
            AppContent(
                authUserFlow = authFlow,
                initialAuthUser = authFlow.value,
                attemptSilentSignInOnLaunch = false,
                injectedViewModel = viewModel,
                onCheckAppUpdate = {
                    com.example.update.AppUpdateEvaluator.evaluate(
                        currentVersionCode = BuildConfig.VERSION_CODE,
                        latestVersionCode = BuildConfig.VERSION_CODE.toLong() + 1L,
                        rawUpdateUrl = testerUrl
                    )
                },
                onOpenUpdateUrl = { url -> openedUrl = url }
            )
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("app_update_banner").assertExists()
        composeTestRule.onNodeWithTag("app_update_button").assertExists().performClick()
        composeTestRule.waitForIdle()
        assertEquals("Update button must open Remote Config update_url", testerUrl, openedUrl)

        // Dismiss banner and ensure app navigation stays interactive
        composeTestRule.onNodeWithTag("app_update_dismiss_button").assertExists().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("app_update_banner").assertDoesNotExist()
        composeTestRule.onNodeWithTag("nav_tab_settings").assertExists().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("account_sync_card").assertExists()
    }

    // 10. LIVE AUDIO WAVEFORM: Renders active indicator and toggles visibility cleanly
    @Test
    fun testLiveAudioWaveformRendersAndTogglesVisibility() {
        val visible = androidx.compose.runtime.mutableStateOf(true)
        val samples = androidx.compose.runtime.mutableStateOf(listOf(0.08f, 0.35f, 0.85f, 0.42f))

        composeTestRule.setContent {
            MyApplicationTheme {
                androidx.compose.animation.AnimatedVisibility(visible = visible.value) {
                    LiveAudioWaveform(amplitudes = samples.value)
                }
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("recording_waveform_indicator").assertExists()
        composeTestRule.onNodeWithText("Mic active • Capturing audio").assertExists()

        // Update live samples while recording
        composeTestRule.runOnUiThread {
            samples.value = listOf(0.15f, 0.65f, 0.95f, 0.50f)
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("recording_waveform_indicator").assertExists()

        // Hide waveform when recording stops
        composeTestRule.runOnUiThread {
            visible.value = false
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("recording_waveform_indicator").assertDoesNotExist()
    }

    // 11. TUTOR AI COPY: Per-message copy button appears on user & tutor bubbles and copies text to ClipboardManager
    @Test
    fun testChatScreenPerMessageCopyButtonWritesToClipboard() {
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("init", ""))

        val sampleMessages = listOf(
            com.example.data.db.ChatMessage(id = 1, role = "user", text = "What does ሰላም mean?", timestamp = 100L),
            com.example.data.db.ChatMessage(id = 2, role = "model", text = "ሰላም (Selam) means peace or hello in Amharic.", timestamp = 200L)
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                com.example.ui.ChatScreen(
                    viewModel = viewModel,
                    chatMessages = sampleMessages,
                    chatInput = "",
                    chatLoading = false
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("chat_copy_button_1").assertExists().assertHasClickAction()
        composeTestRule.onNodeWithTag("chat_copy_button_2").assertExists().assertHasClickAction().performClick()
        composeTestRule.waitForIdle()

        val clipText = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
        assertEquals(
            "Clicking Tutor AI message copy button must copy full reply to system clipboard",
            "ሰላም (Selam) means peace or hello in Amharic.",
            clipText
        )

        val toastText = org.robolectric.shadows.ShadowToast.getTextOfLatestToast() ?: ""
        assertTrue("Copy confirmation toast should appear", toastText.contains("Copied", ignoreCase = true))
    }

    // 12. SHARE-TO-TRANSCRIBE: Intent extraction (ACTION_SEND / ACTION_SEND_MULTIPLE), Auth banner & auto-transcribe handoff
    @Test
    fun testShareIntentExtractionAuthBannerAndAutoTranscribeSingleAndBatch() {
        // 1. Verify ACTION_SEND & ACTION_SEND_MULTIPLE extraction and replay-prevention consumption
        val f1 = java.io.File(app.cacheDir, "wa_ptt_1.opus").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val f2 = java.io.File(app.cacheDir, "tg_voice_2.oga").apply { writeBytes(byteArrayOf(5, 6, 7, 8)) }
        val uri1 = android.net.Uri.fromFile(f1)
        val uri2 = android.net.Uri.fromFile(f2)

        val singleIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "audio/ogg"
            putExtra(android.content.Intent.EXTRA_STREAM, uri1)
        }
        val extractedSingle = com.example.utils.SharedAudioInbox.consumeShareActionFromIntent(singleIntent)
        assertEquals(listOf(uri1), extractedSingle)
        assertTrue(
            "Consuming share intent must clear action/extras to prevent replay on rotation",
            com.example.utils.SharedAudioInbox.extractSharedAudioUris(singleIntent).isEmpty()
        )

        val multiIntent = android.content.Intent(android.content.Intent.ACTION_SEND_MULTIPLE).apply {
            type = "audio/*"
            putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, arrayListOf(uri1, uri2))
        }
        val extractedMulti = com.example.utils.SharedAudioInbox.consumeShareActionFromIntent(multiIntent)
        assertEquals(listOf(uri1, uri2), extractedMulti)
        assertTrue(com.example.utils.SharedAudioInbox.extractSharedAudioUris(multiIntent).isEmpty())

        // 2. Signed-out share stages batch, displays AuthScreen notice, then hands off to Voice tab & auto-transcribes on sign-in
        viewModel.setOfflineMode(true)
        val stagedSingle = kotlinx.coroutines.runBlocking {
            com.example.utils.SharedAudioInbox.stageSharedUris(app, listOf(uri1))
        }
        assertNotNull(stagedSingle)
        assertEquals(1, stagedSingle!!.items.size)
        assertEquals("opus", stagedSingle.items.first().extension)
        assertEquals("audio/ogg", stagedSingle.items.first().mimeType)

        val authFlow = kotlinx.coroutines.flow.MutableStateFlow<com.example.auth.AuthenticatedUser?>(null)
        val pendingState = androidx.compose.runtime.mutableStateOf<com.example.utils.PendingSharedAudioBatch?>(stagedSingle)

        composeTestRule.setContent {
            AppContent(
                authUserFlow = authFlow,
                initialAuthUser = null,
                attemptSilentSignInOnLaunch = false,
                injectedViewModel = viewModel,
                pendingSharedAudio = pendingState.value,
                onConsumePendingSharedAudio = { pendingState.value = null },
                onCustomSignInClick = {
                    authFlow.value = com.example.auth.AuthenticatedUser(
                        uid = "uid_share_tester",
                        email = "share@example.com",
                        displayName = "Share Tester"
                    )
                }
            )
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("auth_pending_share_banner").performScrollTo().assertExists()
        composeTestRule.onNodeWithText("1 shared voice note is ready to transcribe right after sign-in.").assertExists()

        // Sign in -> AppContent consumes pending share, opens Voice tab, saves clip to Library, and auto-transcribes!
        composeTestRule.onNodeWithTag("google_sign_in_button").performScrollTo().performClick()
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(25)
            pendingState.value == null &&
                viewModel.activeTranscriptionText.value.isNotBlank() &&
                viewModel.voiceRecordingsList.value.any { it.name == "wa_ptt_1" }
        }
        assertTrue(viewModel.activeTranscriptionText.value.isNotBlank())
        assertEquals("Single shared voice note must not auto-translate", "", viewModel.activeTranslationText.value)

        // 3. While already signed in on another tab (Tutor AI), sharing 2 voice notes jumps to Voice tab and auto-transcribes batch!
        composeTestRule.onNodeWithTag("nav_tab_tutor").performClick()
        composeTestRule.waitForIdle()

        val stagedBatch = kotlinx.coroutines.runBlocking {
            com.example.utils.SharedAudioInbox.stageSharedUris(app, listOf(uri1, uri2))
        }
        assertNotNull(stagedBatch)
        assertEquals(2, stagedBatch!!.items.size)

        composeTestRule.runOnUiThread {
            pendingState.value = stagedBatch
        }

        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(25)
            pendingState.value == null &&
                !viewModel.isBatchProcessing.value &&
                viewModel.activeTranscriptionText.value.contains("Voice File 1") &&
                viewModel.activeTranscriptionText.value.contains("Voice File 2")
        }
        composeTestRule.onNodeWithTag("voice_transcription_text_field").performScrollTo().assertExists()
        assertEquals("Batch shared voice notes must not auto-translate", "", viewModel.activeTranslationText.value)

        f1.delete()
        f2.delete()
    }

    // 13. KEYBOARD BOTTOM BAR HIDING + ABYSSINIA STUDY BRANDING & DEVELOPED BY HTG ATTRIBUTION
    @Test
    fun testKeyboardHidesBottomNavBarAndBrandingAcrossAuthHeaderAndSettings() {
        val showMainWorkspace = androidx.compose.runtime.mutableStateOf(false)
        val keyboardOpenState = androidx.compose.runtime.mutableStateOf(false)

        composeTestRule.setContent {
            MyApplicationTheme {
                if (!showMainWorkspace.value) {
                    com.example.auth.AuthScreen(
                        attemptSilentSignInOnLaunch = false
                    )
                } else {
                    MainAppScreen(
                        viewModel = viewModel,
                        isKeyboardOpenOverride = keyboardOpenState.value
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("auth_app_icon").assertExists()
        composeTestRule.onNodeWithTag("auth_app_title").assertTextEquals("Abyssinia Study")
        composeTestRule.onNodeWithTag("auth_developed_by_htg").assertExists()
        composeTestRule.onNodeWithText("Developed by HTG").assertExists()

        // Switch to MainAppScreen with reactive keyboard state
        composeTestRule.runOnUiThread {
            showMainWorkspace.value = true
        }
        composeTestRule.waitForIdle()

        // Verify header icon, Abyssinia Study title, Developed by HTG, and bottom bar when keyboard is closed
        composeTestRule.onNodeWithTag("header_app_icon").assertExists()
        composeTestRule.onNodeWithTag("header_app_name").assertTextEquals("Abyssinia Study")
        composeTestRule.onNodeWithTag("header_developed_by_htg").assertTextEquals("Developed by HTG")
        composeTestRule.onNodeWithTag("main_bottom_navigation_bar").assertExists()

        // Navigate to Tutor AI tab and open soft keyboard -> bottom bar hides cleanly so input sits flush
        composeTestRule.onNodeWithTag("nav_tab_tutor").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("chat_input").assertExists()

        composeTestRule.runOnUiThread {
            keyboardOpenState.value = true
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("main_bottom_navigation_bar").assertDoesNotExist()
        composeTestRule.onNodeWithTag("chat_input").assertExists()
        composeTestRule.onNodeWithTag("chat_send_button").assertExists()

        // Close soft keyboard -> bottom bar reappears cleanly
        composeTestRule.runOnUiThread {
            keyboardOpenState.value = false
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("main_bottom_navigation_bar").assertExists()

        // Navigate to Settings tab -> About card shows Abyssinia Study + Developed by HTG
        composeTestRule.onNodeWithTag("nav_tab_settings").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_about_card").performScrollTo().assertExists()
        composeTestRule.onNodeWithTag("settings_app_name").assertTextEquals("Abyssinia Study")
        composeTestRule.onNodeWithTag("settings_developed_by_htg").assertTextEquals("Developed by HTG")
    }

    // 14. PROTOCOLS, OFFLINE PACK MANAGER & SHORTCUT INTENT PARSING
    @Test
    fun testGeminiTranscribeProtocolsPackManagerAndHomeShortcuts() = kotlinx.coroutines.runBlocking {
        // Gemini Transcribe 1 request JSON with and without speaker labels
        val withSpeakers = com.example.data.api.GeminiTranscribeProtocol.buildInteractionRequestJson(
            fileUri = "https://generativelanguage.googleapis.com/v1beta/files/abc",
            mimeType = "audio/ogg",
            speakerLabels = true
        )
        val withSpeakersJson = org.json.JSONObject(withSpeakers)
        assertEquals("gemini-transcribe-1", withSpeakersJson.getString("model"))
        assertEquals("audio/ogg", withSpeakersJson.getJSONArray("input").getJSONObject(0).getString("mime_type"))
        assertEquals(
            "speaker",
            withSpeakersJson.getJSONObject("generation_config")
                .getJSONObject("transcription_config")
                .getJSONObject("mode")
                .getString("diarization_mode")
        )

        val withoutSpeakers = com.example.data.api.GeminiTranscribeProtocol.buildInteractionRequestJson(
            fileUri = "https://generativelanguage.googleapis.com/v1beta/files/abc",
            mimeType = "audio/m4a",
            speakerLabels = false
        )
        assertFalse(withoutSpeakers.contains("diarization_mode"))

        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/files/xyz",
            com.example.data.api.GeminiTranscribeProtocol.extractUploadedFileUri(
                """{"file":{"uri":"https://generativelanguage.googleapis.com/v1beta/files/xyz"}}"""
            )
        )
        assertEquals("Speaker 1", com.example.data.api.GeminiTranscribeProtocol.formatSpeakerTag("spk:0"))
        assertEquals("Speaker 2", com.example.data.api.GeminiTranscribeProtocol.formatSpeakerTag("spk:1"))

        val interactionJson = """
            {
              "steps": [
                {
                  "outputs": [
                    {"text": "ሰላም", "speaker": "spk:0"},
                    {"text": "እንዴት ነህ?", "speaker": "spk:0"},
                    {"text": "ደህና ነኝ", "speaker": "spk:1"}
                  ]
                }
              ]
            }
        """.trimIndent()
        val diarized = com.example.data.api.GeminiTranscribeProtocol.extractTranscriptFromInteraction(interactionJson, includeSpeakers = true)
        assertEquals("Speaker 1: ሰላም እንዴት ነህ?\nSpeaker 2: ደህና ነኝ", diarized)

        // Gemini Transcribe Live 1 protocol serialization & parsing
        val setupJson = com.example.audio.GeminiTranscribeLiveProtocol.buildSetupMessageJson("Amharic (አማርኛ)", speakerLabels = true)
        val setupObj = org.json.JSONObject(setupJson).getJSONObject("setup")
        assertEquals("models/gemini-transcribe-live-1", setupObj.getString("model"))
        assertTrue(setupJson.contains("Speaker 1:"))
        val chunkJson = com.example.audio.GeminiTranscribeLiveProtocol.buildRealtimePcmChunkJson(byteArrayOf(1, 2, 3, 4))
        val chunkMime = org.json.JSONObject(chunkJson)
            .getJSONObject("realtime_input")
            .getJSONArray("media_chunks")
            .getJSONObject(0)
            .getString("mime_type")
        assertEquals("audio/pcm;rate=16000", chunkMime)
        assertEquals(
            com.example.audio.LiveServerEvent.SetupComplete,
            com.example.audio.GeminiTranscribeLiveProtocol.extractServerEvent("""{"setupComplete":{}}""")
        )
        val transcriptEvt = com.example.audio.GeminiTranscribeLiveProtocol.extractServerEvent(
            """{"serverContent":{"inputTranscription":{"text":"ሰላም"},"turnComplete":true}}"""
        )
        assertEquals(com.example.audio.LiveServerEvent.TranscriptText("ሰላም", true), transcriptEvt)
        val errEvt = com.example.audio.GeminiTranscribeLiveProtocol.extractServerEvent("""{"error":{"message":"Quota exceeded"}}""")
        assertEquals(com.example.audio.LiveServerEvent.Error("Quota exceeded"), errEvt)

        // OcrLanguagePackManager atomic download + HybridOcrRouter offline Amharic vs English + delete
        val payload = ByteArray(128) { 42 }
        val mockHttp = okhttp3.OkHttpClient.Builder()
            .addInterceptor { chain ->
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(okhttp3.ResponseBody.create(null, payload))
                    .header("Content-Length", payload.size.toString())
                    .build()
            }
            .build()
        val packManager = com.example.ocr.OcrLanguagePackManager(app, httpClient = mockHttp, minValidBytes = 64L)
        packManager.deletePack(com.example.ocr.OcrLanguagePack.AMHARIC)
        packManager.deletePack(com.example.ocr.OcrLanguagePack.ENGLISH)
        assertFalse(packManager.isPackInstalled(com.example.ocr.OcrLanguagePack.AMHARIC))

        val progressSeen = mutableListOf<Float?>()
        val dlResult = packManager.downloadPack(com.example.ocr.OcrLanguagePack.AMHARIC) { progressSeen.add(it) }
        assertTrue(dlResult.isSuccess)
        assertEquals(128L, dlResult.getOrNull())
        assertTrue(packManager.isPackInstalled(com.example.ocr.OcrLanguagePack.AMHARIC))
        assertTrue(progressSeen.contains(1f))

        val fakeImg = java.io.File.createTempFile("hybrid_test", ".jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val runner = object : com.example.ocr.LocalOcrRunner {
            override suspend fun recognizeWithTesseract(imageFile: java.io.File, dataPath: String, languages: String): String =
                "TESS($languages): ሰላም"
            override suspend fun recognizeWithMlKit(imageFile: java.io.File): String = "MLKIT: Hello"
        }
        try {
            val amhOffline = com.example.ocr.HybridOcrRouter.execute(
                imageFile = fakeImg,
                sourceLangHint = "Amharic (አማርኛ)",
                engineMode = com.example.ocr.OcrEngineMode.AUTOMATIC,
                isOfflineMode = true,
                packManager = packManager,
                localRunner = runner,
                onlineGeminiScan = { com.example.data.OcrResult() }
            )
            assertEquals("TESS(amh): ሰላም", amhOffline.transcription)

            val engOffline = com.example.ocr.HybridOcrRouter.execute(
                imageFile = fakeImg,
                sourceLangHint = "English",
                engineMode = com.example.ocr.OcrEngineMode.AUTOMATIC,
                isOfflineMode = true,
                packManager = packManager,
                localRunner = runner,
                onlineGeminiScan = { com.example.data.OcrResult() }
            )
            assertEquals("MLKIT: Hello", engOffline.transcription)
        } finally {
            fakeImg.delete()
            packManager.deletePack(com.example.ocr.OcrLanguagePack.AMHARIC)
        }
        assertFalse(packManager.isPackInstalled(com.example.ocr.OcrLanguagePack.AMHARIC))

        // HomeShortcutManager launch intent building & replay-safe consumption
        val ocrIntent = com.example.utils.HomeShortcutManager.buildLaunchIntent(app, com.example.utils.AppShortcutTarget.OCR)
        assertEquals(com.example.utils.AppShortcutTarget.OCR, com.example.utils.HomeShortcutManager.consumeShortcutTarget(ocrIntent))
        assertNull(com.example.utils.HomeShortcutManager.extractShortcutTarget(ocrIntent))

        val voiceIntent = com.example.utils.HomeShortcutManager.buildLaunchIntent(app, com.example.utils.AppShortcutTarget.VOICE)
        assertEquals(com.example.utils.AppShortcutTarget.VOICE, com.example.utils.HomeShortcutManager.consumeShortcutTarget(voiceIntent))
        assertNull(com.example.utils.HomeShortcutManager.extractShortcutTarget(voiceIntent))
    }

    // 15. HYBRID OCR PICKER SHEET, INFO DIALOG, LIVE TOGGLE, SPEAKER LABELS & SHORTCUT ROUTING
    @Test
    fun testHybridOcrPickerVoiceLiveControlsSettingsAndShortcutRouting() {
        val authFlow = kotlinx.coroutines.flow.MutableStateFlow<com.example.auth.AuthenticatedUser?>(null)
        val pendingShortcut = androidx.compose.runtime.mutableStateOf<com.example.utils.AppShortcutTarget?>(
            com.example.utils.AppShortcutTarget.OCR
        )

        composeTestRule.setContent {
            AppContent(
                authUserFlow = authFlow,
                initialAuthUser = null,
                attemptSilentSignInOnLaunch = false,
                injectedViewModel = viewModel,
                pendingShortcutTarget = pendingShortcut.value,
                onConsumePendingShortcutTarget = { pendingShortcut.value = null },
                onCustomSignInClick = {
                    authFlow.value = com.example.auth.AuthenticatedUser(
                        uid = "uid_shortcut_tester",
                        email = "shortcut@example.com",
                        displayName = "Shortcut Tester"
                    )
                }
            )
        }

        // Sign in while OCR shortcut target is queued -> lands straight on OCR tab
        composeTestRule.onNodeWithTag("google_sign_in_button").performScrollTo().performClick()
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            pendingShortcut.value == null
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("ocr_pin_shortcut_button").assertExists()
        composeTestRule.onNodeWithTag("ocr_engine_selector_row").assertExists()

        // Open info dialog and dismiss
        composeTestRule.onNodeWithTag("ocr_engine_info_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("ocr_engine_info_ok_button").assertExists().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("ocr_engine_info_ok_button").assertDoesNotExist()

        // Open OCR engine picker sheet -> verify all 4 options and both language packs, then select Tesseract
        composeTestRule.onNodeWithTag("ocr_engine_selector_row").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("ocr_engine_option_automatic").assertExists()
        composeTestRule.onNodeWithTag("ocr_engine_option_online_gemini").assertExists()
        composeTestRule.onNodeWithTag("ocr_engine_option_tesseract").assertExists()
        composeTestRule.onNodeWithTag("ocr_engine_option_ml_kit").assertExists()
        composeTestRule.onNodeWithTag("sheet_ocr_pack_eng").performScrollTo().assertExists()
        composeTestRule.onNodeWithTag("sheet_ocr_pack_amh").performScrollTo().assertExists()
        composeTestRule.onNodeWithTag("ocr_engine_option_tesseract").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertEquals(com.example.ocr.OcrEngineMode.TESSERACT, viewModel.ocrEngineMode.value)

        // Dispatch Voice shortcut while signed in -> jumps straight to Voice tab
        composeTestRule.runOnUiThread {
            pendingShortcut.value = com.example.utils.AppShortcutTarget.VOICE
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("voice_pin_shortcut_button").assertExists()
        composeTestRule.onNodeWithTag("voice_mode_standard_button").assertExists()
        composeTestRule.onNodeWithTag("voice_mode_live_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals(com.example.audio.VoiceCaptureMode.LIVE, viewModel.voiceCaptureMode.value)

        composeTestRule.onNodeWithTag("voice_speaker_labels_switch").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertTrue(viewModel.speakerLabelsEnabled.value)

        // Settings tab exposes OCR engine card, downloadable language packs & Home Screen Shortcuts for both tools
        composeTestRule.onNodeWithTag("nav_tab_settings").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_ocr_engine_card").performScrollTo().assertExists()
        composeTestRule.onNodeWithTag("settings_ocr_pack_eng").performScrollTo().assertExists()
        composeTestRule.onNodeWithTag("settings_ocr_pack_amh").performScrollTo().assertExists()
        composeTestRule.onNodeWithTag("settings_home_shortcuts_card").performScrollTo().assertExists()
        composeTestRule.onNodeWithTag("settings_pin_ocr_shortcut_button").performScrollTo().assertExists()
        composeTestRule.onNodeWithTag("settings_pin_voice_shortcut_button").performScrollTo().assertExists()
    }

    // 16. 100+ PAGE PDF STUDY SCAN CARD & STREAMING OUTPUT ISOLATED TO OCR BOX
    @Test
    fun testOcrPdfPreviewCardFastScanStreamsIntoOcrBoxIsolatedFromVoice() {
        val pdfFile = java.io.File(app.cacheDir, "amharic_textbook_140pp.pdf").apply {
            writeBytes("%PDF-1.4\n%%EOF".toByteArray())
            deleteOnExit()
        }
        val fakeBuiltIn = object : com.example.ai.BuiltInGeminiAiClient {
            override suspend fun transcribeAudio(audioBytes: ByteArray, mimeType: String, prompt: String): String = ""
            override suspend fun performImageOcr(imageBytes: ByteArray, mimeType: String, prompt: String): String = ""
            override suspend fun generateText(
                systemInstruction: String?,
                messages: List<Pair<String, String>>,
                temperature: Float?
            ): String = ""
            override fun scanPdfDocumentStream(
                pdfBytes: ByteArray,
                prompt: String,
                fastMode: Boolean
            ): kotlinx.coroutines.flow.Flow<String> = kotlinx.coroutines.flow.flow {
                emit("[p. 1–10] ሰላም ዓለም\n")
                emit("[p. 11–20] ትምህርት ቤት")
            }
        }
        val testRepo = com.example.data.WorkspaceRepository(
            dao = MockDao(),
            byokKeyManager = null,
            builtInAiClient = fakeBuiltIn
        )
        viewModel.setRepositoryForTesting(testRepo)
        viewModel.setSelectedPdfForTesting(
            com.example.ocr.SelectedPdfDocument(
                uri = null,
                localFilePath = pdfFile.absolutePath,
                displayName = "amharic_textbook_140pp.pdf",
                pageCount = 140,
                sizeBytes = 2_400_000L
            )
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                MainAppScreen(viewModel = viewModel)
            }
        }

        composeTestRule.onNodeWithTag("nav_tab_ocr").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("ocr_pick_pdf_button").performScrollTo().assertExists()
        composeTestRule.onNodeWithTag("ocr_pdf_preview_card").performScrollTo().assertExists()
        composeTestRule.onNodeWithTag("ocr_pdf_mode_fast").performScrollTo().assertExists()
        composeTestRule.onNodeWithTag("ocr_pdf_mode_verbatim").performScrollTo().assertExists()
        composeTestRule.onNodeWithTag("ocr_pdf_range_start").performScrollTo().performTextInput("1")
        composeTestRule.onNodeWithTag("ocr_pdf_range_end").performScrollTo().performTextInput("20")
        composeTestRule.onNodeWithTag("ocr_scan_pdf_button").performScrollTo().performClick()

        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(25)
            !viewModel.ocrLoading.value && viewModel.ocrExtractedText.value.contains("ትምህርት ቤት")
        }

        composeTestRule.onNodeWithTag("ocr_extracted_text_field").assertTextContains("ትምህርት ቤት", substring = true)
        assertEquals("PDF scan must not auto-translate", "", viewModel.ocrTranslationText.value)
        assertEquals("PDF scan must not pollute Voice tab", "", viewModel.activeTranscriptionText.value)
    }

    // 17. SETTINGS GEMINI NATURAL SPEECH TTS PRESETS & PROTOCOL VALIDATION
    @Test
    fun testSettingsTtsVoicePresets() {
        composeTestRule.setContent {
            MyApplicationTheme {
                MainAppScreen(viewModel = viewModel)
            }
        }

        // Settings tab: Gemini TTS toggle, voice presets & Preview button
        composeTestRule.onNodeWithTag("nav_tab_settings").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("settings_tts_voice_card").performScrollTo().assertExists()
        composeTestRule.onNodeWithTag("settings_gemini_tts_switch").performScrollTo().assertExists()
        composeTestRule.onNodeWithTag("settings_tts_voice_Zephyr").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertEquals(com.example.audio.TtsVoicePreset.ZEPHYR, viewModel.ttsVoicePreset.value)
        composeTestRule.onNodeWithTag("settings_tts_preview_button").performScrollTo().assertExists().assertHasClickAction()

        // Toggle Gemini TTS off -> Verify state updates, then toggle back on
        composeTestRule.onNodeWithTag("settings_gemini_tts_switch").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertFalse(viewModel.geminiTtsEnabled.value)
        composeTestRule.onNodeWithTag("settings_gemini_tts_switch").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertTrue(viewModel.geminiTtsEnabled.value)

        // Gemini 3.8 TTS REST JSON omits temperature/topK/topP/maxOutputTokens and sets AUDIO + voiceName
        val ttsReqJson = com.example.audio.GeminiTtsRestProtocol.buildTtsRequestJson(
            prompt = "Read aloud: ሰላም",
            voiceName = "Puck"
        )
        val ttsGenConfig = org.json.JSONObject(ttsReqJson).getJSONObject("generationConfig")
        assertEquals("AUDIO", ttsGenConfig.getJSONArray("responseModalities").getString(0))
        assertEquals(
            "Puck",
            ttsGenConfig.getJSONObject("speechConfig")
                .getJSONObject("voiceConfig")
                .getJSONObject("prebuiltVoiceConfig")
                .getString("voiceName")
        )
        assertFalse(ttsGenConfig.has("temperature"))
        assertFalse(ttsGenConfig.has("topK"))
        assertFalse(ttsGenConfig.has("topP"))
        assertFalse(ttsGenConfig.has("maxOutputTokens"))
    }

    // 18. REVIEW TAB FIDEL DETAIL & FLASHCARD GEMINI PRONUNCIATION SPEAKER BUTTONS
    @Test
    @Config(qualifiers = "w411dp-h915dp")
    fun testReviewFidelAndFlashcardSpeakerButtons() {
        composeTestRule.setContent {
            MyApplicationTheme {
                MainAppScreen(viewModel = viewModel)
            }
        }

        composeTestRule.onNodeWithTag("nav_tab_review").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("fidel_glyph_ሀ").assertExists().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("fidel_detail_card").assertExists()
        composeTestRule.onNodeWithTag("fidel_speak_button").assertExists().assertHasClickAction()

        composeTestRule.onNodeWithText("🃏 Flashcards").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("flashcard_speak_button").assertExists().assertHasClickAction()
    }
}



