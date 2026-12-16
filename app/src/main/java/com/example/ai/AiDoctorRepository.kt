@file:OptIn(com.google.firebase.ai.type.PublicPreviewAPI::class)

package com.example.ai

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.LiveSession
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.RetrievalConfig
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.SpeechMetadata
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.ToolConfig
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.liveGenerationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout

data class GroundingSource(
    val title: String,
    val uri: String,
    val isMapsSource: Boolean = false
)

data class GroundedAiResult(
    val text: String,
    val sources: List<GroundingSource>,
    val searchEntryPointHtml: String? = null
)

class AiDoctorRepository {
    companion object {
        private const val TAG = "AiDoctorRepo"
        private const val PRIMARY_TIMEOUT_MS = 25_000L
        private const val FALLBACK_TIMEOUT_MS = 35_000L
        private val TRANSIENT_HTTP_REGEX = Regex("\\b(?:429|503|504)\\b")
        private val NON_TRANSIENT_HTTP_REGEX = Regex("\\b(?:400|401|403)\\b")
        private val TRANSIENT_PHRASES = listOf(
            "unavailable", "overloaded", "high demand", "resource exhausted",
            "resource_exhausted", "quota", "rate limit", "too many requests", "deadline exceeded"
        )
    }

    private val doctorInstruction = content("system") {
        text(
            """
            You are Tanvir's Mobile Care AI Doctor, an Android hardware, camera, network, battery, and storage specialist.
            Answer accurately using only verified diagnostic facts provided in the prompt. Never fabricate device readings,
            cellular dBm, 5G status, or fake repair guarantees. Explain Android OS permission or security boundaries honestly.
            Respond in Bengali by default unless the user writes or requests English.
            """.trimIndent()
        )
    }

    private fun buildStandardModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
            modelName = modelName,
            systemInstruction = doctorInstruction,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private val primaryChatModel by lazy {
        buildStandardModel("gemini-4-hydrogen", ThinkingLevel.LOW)
    }

    private val fallbackChatModel by lazy {
        buildStandardModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL)
    }

    private val deepThinkingModel by lazy {
        // High thinking uses gemini-4-carbon with ThinkingLevel.HIGH and NO maxOutputTokens cap.
        Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
            modelName = "gemini-4-carbon",
            systemInstruction = doctorInstruction,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.HIGH
                }
            }
        )
    }

    private val searchGroundedPrimary by lazy {
        Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
            modelName = "gemini-4-hydrogen",
            systemInstruction = doctorInstruction,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.LOW
                }
            },
            tools = listOf(Tool.googleSearch())
        )
    }

    private val searchGroundedFallback by lazy {
        Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
            modelName = "gemini-3.5-flash-lite",
            systemInstruction = doctorInstruction,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            },
            tools = listOf(Tool.googleSearch())
        )
    }

    private fun mapsGroundedModel(modelName: String, level: ThinkingLevel, languageCode: String): GenerativeModel =
        Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
            modelName = modelName,
            systemInstruction = doctorInstruction,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            toolConfig = ToolConfig(
                retrievalConfig = RetrievalConfig.builder()
                    .setLanguageCode(languageCode)
                    .build()
            ),
            tools = listOf(Tool.googleMaps())
        )

    private fun ttsModel(modelName: String, languageCode: String): GenerativeModel =
        Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.AUDIO)
                speechConfig = SpeechConfig(
                    voice = Voice("Kore"),
                    languageCode = languageCode
                )
            }
        )

    private fun isTransientFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || NON_TRANSIENT_HTTP_REGEX.containsMatchIn(msg)) return false
            return TRANSIENT_HTTP_REGEX.containsMatchIn(msg) ||
                TRANSIENT_PHRASES.any { it in msg }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel = primaryChatModel,
        fallback: GenerativeModel = fallbackChatModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; switching to fallback", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientFailure(e)) throw e
            Log.w(TAG, "Primary model hit transient error; switching to fallback", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun streamChatTurn(
        history: List<Content>,
        userPrompt: String,
        deepThinking: Boolean,
        onChunk: (String) -> Unit
    ): String {
        return if (deepThinking) {
            try {
                withTimeout(55_000L) {
                    val chat = deepThinkingModel.startChat(history = history)
                    val buffer = StringBuilder()
                    chat.sendMessageStream(userPrompt).collect { chunk ->
                        val delta = chunk.text
                        if (!delta.isNullOrEmpty()) {
                            buffer.append(delta)
                            onChunk(buffer.toString())
                        }
                    }
                    buffer.toString()
                }
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                Log.w(TAG, "Deep thinking model timed out; falling back to standard model", e)
                streamStandardChatTurn(history, userPrompt, onChunk)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isTransientFailure(e)) throw e
                Log.w(TAG, "Deep thinking transient error; falling back to standard model", e)
                streamStandardChatTurn(history, userPrompt, onChunk)
            }
        } else {
            streamStandardChatTurn(history, userPrompt, onChunk)
        }
    }

    private suspend fun streamStandardChatTurn(
        history: List<Content>,
        userPrompt: String,
        onChunk: (String) -> Unit
    ): String = runWithFallback { model ->
        val chat = model.startChat(history = history)
        val buffer = StringBuilder()
        chat.sendMessageStream(userPrompt).collect { chunk ->
            val delta = chunk.text
            if (!delta.isNullOrEmpty()) {
                buffer.append(delta)
                onChunk(buffer.toString())
            }
        }
        buffer.toString()
    }

    suspend fun searchWebFixes(query: String): GroundedAiResult {
        val response = runWithFallback(searchGroundedPrimary, searchGroundedFallback) { model ->
            model.generateContent(query)
        }
        val text = response.text.orEmpty()
        val metadata = response.candidates.firstOrNull()?.groundingMetadata
        val sources = metadata?.groundingChunks.orEmpty().mapNotNull { chunk ->
            val web = chunk.web ?: return@mapNotNull null
            val uri = web.uri ?: return@mapNotNull null
            GroundingSource(
                title = web.title ?: uri,
                uri = uri,
                isMapsSource = false
            )
        }.distinctBy { it.uri }

        return GroundedAiResult(
            text = text,
            sources = sources,
            searchEntryPointHtml = metadata?.searchEntryPoint?.renderedContent
        )
    }

    suspend fun findRepairCentersWithMaps(query: String, languageCode: String): GroundedAiResult {
        val primaryMaps = mapsGroundedModel("gemini-4-hydrogen", ThinkingLevel.LOW, languageCode)
        val fallbackMaps = mapsGroundedModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, languageCode)
        val response = runWithFallback(primaryMaps, fallbackMaps) { model ->
            model.generateContent(query)
        }
        val text = response.text.orEmpty()
        val metadata = response.candidates.firstOrNull()?.groundingMetadata
        val sources = metadata?.groundingChunks.orEmpty().mapNotNull { chunk ->
            val maps = chunk.maps ?: return@mapNotNull null
            val uri = maps.uri ?: return@mapNotNull null
            GroundingSource(
                title = maps.title ?: "Repair Service Center",
                uri = uri,
                isMapsSource = true
            )
        }.distinctBy { it.uri }

        return GroundedAiResult(text = text, sources = sources)
    }

    suspend fun synthesizeSpeechWav(textToRead: String, languageCode: String): ByteArray {
        val primaryTts = ttsModel("gemini-3.8-flash-tts", languageCode)
        val fallbackTts = ttsModel("gemini-3.8-flash-lite-tts", languageCode)
        val prompt = content {
            text(
                text = textToRead.take(1500),
                speechMetadata = SpeechMetadata(style = "calm, clear diagnostic technician")
            )
        }
        val response = runWithFallback(primaryTts, fallbackTts) { model ->
            model.generateContent(prompt)
        }
        val part = response.candidates.firstOrNull()?.content?.parts
            ?.firstOrNull { it is InlineDataPart } as? InlineDataPart
            ?: throw IllegalStateException("TTS model did not return audio bytes.")
        return part.inlineData
    }

    suspend fun startLiveVoiceSession(diagnosticContext: String): LiveSession {
        val liveModel = Firebase.ai(backend = GenerativeBackend.googleAI()).liveModel(
            modelName = "gemini-3.1-flash-live-preview",
            systemInstruction = content("system") {
                text(
                    "You are Tanvir's Mobile Care live voice assistant. Keep spoken answers concise and accurate based on this device snapshot:\n$diagnosticContext"
                )
            },
            generationConfig = liveGenerationConfig {
                responseModality = ResponseModality.AUDIO
            }
        )
        val session = liveModel.connect()
        session.startAudioConversation()
        return session
    }
}
