package com.example.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ocr.OcrEngineMode
import com.example.ocr.OcrLanguagePack
import com.example.ocr.OcrLanguagePackState
import com.example.utils.AppShortcutTarget
import com.example.utils.HomeShortcutManager
import kotlin.math.roundToInt

fun requestPinShortcutWithFeedback(context: Context, target: AppShortcutTarget): Boolean {
    val requested = HomeShortcutManager.requestPinShortcut(context, target)
    val label = context.getString(target.longLabelRes)
    val message = if (requested) {
        context.getString(R.string.shortcut_pin_requested, label)
    } else {
        context.getString(R.string.shortcut_pin_unsupported)
    }
    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    return requested
}

@Composable
fun OcrEngineSelectorRow(
    selectedMode: OcrEngineMode,
    onOpenPicker: () -> Unit,
    onOpenInfo: () -> Unit,
    rowTestTag: String,
    infoTestTag: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(topStart = 14.dp, bottomStart = 14.dp))
                    .clickable(onClick = onOpenPicker)
                    .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
                    .testTag(rowTestTag),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.ocr_engine_section_title),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = selectedMode.shortLabel,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = Icons.Default.ArrowDropDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = onOpenInfo,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag(infoTestTag)
            ) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = stringResource(R.string.ocr_engine_info_description),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OcrEnginePickerBottomSheet(
    selectedMode: OcrEngineMode,
    languagePacks: List<OcrLanguagePackState>,
    onSelectMode: (OcrEngineMode) -> Unit,
    onDownloadPack: (OcrLanguagePack) -> Unit,
    onDeletePack: (OcrLanguagePack) -> Unit,
    onDismiss: () -> Unit,
    isRescanFlow: Boolean = false
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("ocr_engine_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = if (isRescanFlow) {
                    stringResource(R.string.ocr_rescan_change_engine)
                } else {
                    stringResource(R.string.ocr_engine_section_title)
                },
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(modifier = Modifier.height(4.dp))

            val options = listOf(
                Triple(OcrEngineMode.AUTOMATIC, R.string.ocr_engine_automatic, R.string.ocr_engine_automatic_subtitle),
                Triple(OcrEngineMode.ONLINE_GEMINI, R.string.ocr_engine_online_gemini, R.string.ocr_engine_online_gemini_subtitle),
                Triple(OcrEngineMode.TESSERACT, R.string.ocr_engine_tesseract, R.string.ocr_engine_tesseract_subtitle),
                Triple(OcrEngineMode.ML_KIT, R.string.ocr_engine_ml_kit, R.string.ocr_engine_ml_kit_subtitle)
            )

            options.forEach { (mode, titleRes, subtitleRes) ->
                val isSelected = mode == selectedMode
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 54.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                            else MaterialTheme.colorScheme.surface
                        )
                        .clickable { onSelectMode(mode) }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .testTag("ocr_engine_option_${mode.storageKey}"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(titleRes),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(subtitleRes),
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    RadioButton(
                        selected = isSelected,
                        onClick = null
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
            Spacer(modifier = Modifier.height(6.dp))

            OcrLanguageDataList(
                languagePacks = languagePacks,
                onDownloadPack = onDownloadPack,
                onDeletePack = onDeletePack,
                tagPrefix = "sheet_ocr_pack"
            )
        }
    }
}

@Composable
fun OcrLanguageDataList(
    languagePacks: List<OcrLanguagePackState>,
    onDownloadPack: (OcrLanguagePack) -> Unit,
    onDeletePack: (OcrLanguagePack) -> Unit,
    tagPrefix: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = stringResource(R.string.ocr_language_data_title),
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )

        languagePacks.forEach { state ->
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("${tagPrefix}_${state.pack.code}"),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = state.pack.displayName,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            val statusText = when {
                                state.isDownloading && state.progress != null ->
                                    stringResource(R.string.ocr_pack_downloading_pct, (state.progress * 100f).roundToInt().coerceIn(0, 100))
                                state.isDownloading ->
                                    stringResource(R.string.ocr_pack_downloading)
                                state.isDownloaded ->
                                    stringResource(R.string.ocr_pack_downloaded, state.formattedSize())
                                else ->
                                    stringResource(R.string.ocr_pack_not_downloaded, state.pack.approxSizeLabel)
                            }
                            Text(
                                text = statusText,
                                fontSize = 11.sp,
                                color = if (state.isDownloaded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (state.isDownloaded && !state.isDownloading) {
                            IconButton(
                                onClick = { onDeletePack(state.pack) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("${tagPrefix}_delete_${state.pack.code}")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "${stringResource(R.string.ocr_pack_delete)} ${state.pack.displayName}",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        } else {
                            FilledTonalButton(
                                onClick = { onDownloadPack(state.pack) },
                                enabled = !state.isDownloading,
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("${tagPrefix}_download_${state.pack.code}")
                            ) {
                                Text(
                                    text = if (state.isDownloading) {
                                        stringResource(R.string.ocr_pack_downloading)
                                    } else {
                                        stringResource(R.string.ocr_pack_download)
                                    },
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    if (state.isDownloading) {
                        val p = state.progress
                        if (p != null && p > 0f) {
                            LinearProgressIndicator(
                                progress = { p.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }

                    if (!state.error.isNullOrBlank()) {
                        Text(
                            text = state.error,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun OcrEngineInfoDialog(
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("ocr_engine_info_dialog"),
        title = {
            Text(
                text = stringResource(R.string.ocr_engine_info_title),
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Text(
                text = stringResource(R.string.ocr_engine_info_body),
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("ocr_engine_info_ok_button")
            ) {
                Text("OK", fontWeight = FontWeight.Bold)
            }
        }
    )
}
