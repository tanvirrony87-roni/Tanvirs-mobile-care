package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.WebView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.MobileCareViewModel
import com.example.i18n.AppLanguage
import com.example.i18n.AppStrings
import com.example.ui.components.DiagnosticCard
import com.example.ui.components.DiagnosticSeverity
import com.example.ui.components.PrimaryTouchButton
import com.example.ui.components.SecondaryTouchButton
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.SurfaceElevated
import com.example.ui.theme.TextSecondary

@Composable
fun AiDoctorScreen(vm: MobileCareViewModel) {
    val context = LocalContext.current
    val lang by vm.language.collectAsStateWithLifecycle()
    val strings = AppStrings.get(lang)
    val aiState by vm.aiState.collectAsStateWithLifecycle()
    val isTtsPlaying by vm.isTtsPlaying.collectAsStateWithLifecycle()

    var input by remember { mutableStateOf("") }
    var areaInput by remember { mutableStateOf("Dhaka") }

    val audioPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            vm.startLiveVoice()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        SectionHeader(
            title = strings.aiDoctor,
            subtitle = strings.aiDisclaimer,
            icon = Icons.Default.Psychology
        )

        DiagnosticCard(containerColor = SurfaceElevated) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(strings.aiDeepThinking, style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (lang == AppLanguage.EN) "Uses Gemini Deep Thinking for complex diagnostics" else "জটিল সমস্যার গভীর বিশ্লেষণ",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
                Switch(
                    checked = aiState.isDeepThinkingEnabled,
                    onCheckedChange = { vm.toggleDeepThinking(it) },
                    modifier = Modifier.testTag("ai_deep_thinking_switch")
                )
            }

            Spacer(Modifier.height(10.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryTouchButton(
                    text = strings.aiSearchGrounding,
                    icon = Icons.Default.Search,
                    testTag = "ai_search_grounding_btn",
                    enabled = !aiState.isGenerating,
                    onClick = { vm.runWebGroundedTroubleshooting(input.ifBlank { null }) },
                    modifier = Modifier.weight(1f)
                )
                PrimaryTouchButton(
                    text = if (aiState.isLiveVoiceActive) strings.aiEndLiveVoice else strings.aiLiveVoice,
                    icon = if (aiState.isLiveVoiceActive) Icons.Default.CallEnd else Icons.Default.Mic,
                    testTag = "ai_live_voice_btn",
                    containerColor = if (aiState.isLiveVoiceActive) StatusError else CyanAccent,
                    enabled = !aiState.isLiveVoiceConnecting,
                    onClick = {
                        if (aiState.isLiveVoiceActive) {
                            vm.stopLiveVoice()
                        } else {
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (granted) vm.startLiveVoice() else audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = areaInput,
                    onValueChange = { areaInput = it },
                    label = { Text(if (lang == AppLanguage.EN) "City / Area" else "এলাকা / শহর") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                SecondaryTouchButton(
                    text = strings.aiMapsRepairCenters,
                    icon = Icons.Default.LocationOn,
                    testTag = "ai_maps_grounding_btn",
                    enabled = !aiState.isGenerating,
                    onClick = { vm.runMapsRepairSearch(areaInput) }
                )
            }

            if (aiState.isLiveVoiceActive) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.GraphicEq, contentDescription = null, tint = StatusSuccess)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (lang == AppLanguage.EN) "Live Voice Conversation Active (Speak now)" else "লাইভ ভয়েস কল চালু আছে (এখন কথা বলুন)",
                        style = MaterialTheme.typography.labelLarge,
                        color = StatusSuccess
                    )
                }
            }
        }

        if (aiState.isGenerating || aiState.isTtsLoading || aiState.isLiveVoiceConnecting) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = CyanAccent)
        }

        if (!aiState.errorMessage.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(aiState.errorMessage!!, style = MaterialTheme.typography.bodySmall, color = StatusError)
        }

        Spacer(Modifier.height(8.dp))

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (aiState.messages.isEmpty()) {
                item {
                    DiagnosticCard {
                        Text(
                            if (lang == AppLanguage.EN) {
                                "Ask anything about your phone's Camera NotReadableError, DNS, Battery, or Storage. Your live diagnostic readings are shared automatically."
                            } else {
                                "ক্যামেরার NotReadableError, নেটওয়ার্ক DNS, ব্যাটারি বা স্টোরেজ সমস্যা সম্পর্কে যেকোনো প্রশ্ন করুন। আপনার লাইভ ডিভাইস তথ্য স্বয়ংক্রিয়ভাবে বিশ্লেষিত হবে।"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary
                        )
                    }
                }
            }

            items(aiState.messages, key = { it.id }) { msg ->
                DiagnosticCard(
                    containerColor = if (msg.isUser) ElectricBlue.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = if (msg.isUser) "You" else strings.aiDoctor,
                                style = MaterialTheme.typography.labelMedium,
                                color = CyanAccent
                            )
                            if (msg.isDeepThinking) {
                                StatusPill("Deep Think", DiagnosticSeverity.INFO)
                            }
                        }
                        if (!msg.isUser && msg.text.isNotBlank()) {
                            IconButton(
                                onClick = {
                                    if (isTtsPlaying) vm.stopTtsAudio() else vm.readTextAloudWithTts(msg.text)
                                }
                            ) {
                                Icon(
                                    imageVector = if (isTtsPlaying) Icons.Default.Stop else Icons.Default.VolumeUp,
                                    contentDescription = strings.aiReadAloud,
                                    tint = CyanAccent
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(msg.text, style = MaterialTheme.typography.bodyMedium)

                    if (msg.sources.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        val hasMaps = msg.sources.any { it.isMapsSource }
                        if (hasMaps) {
                            Text(
                                text = "Google Maps",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.SansSerif,
                                    fontSize = 13.sp
                                ),
                                color = Color(0xFFE2E8F0)
                            )
                            Spacer(Modifier.height(4.dp))
                        }
                        msg.sources.forEach { src ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        try {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(src.uri)))
                                        } catch (_: Exception) {
                                        }
                                    }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (src.isMapsSource) Icons.Default.LocationOn else Icons.Default.OpenInNew,
                                    contentDescription = src.title,
                                    tint = CyanAccent
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = src.title,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = CyanAccent
                                )
                            }
                        }
                    }

                    if (!msg.searchEntryPointHtml.isNullOrBlank()) {
                        Spacer(Modifier.height(8.dp))
                        AndroidView(
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    setBackgroundColor(android.graphics.Color.TRANSPARENT)
                                    loadDataWithBaseURL(null, msg.searchEntryPointHtml, "text/html", "UTF-8", null)
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(72.dp)
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text(strings.aiAskHint) },
                maxLines = 3,
                modifier = Modifier
                    .weight(1f)
                    .testTag("ai_chat_input")
            )
            PrimaryTouchButton(
                text = strings.aiSend,
                icon = Icons.AutoMirrored.Filled.Send,
                testTag = "ai_send_btn",
                enabled = input.isNotBlank() && !aiState.isGenerating,
                onClick = {
                    val toSend = input
                    input = ""
                    vm.sendAiMessage(toSend)
                }
            )
        }
    }
}
