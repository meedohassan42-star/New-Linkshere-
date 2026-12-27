package com.example.data

import android.util.Log
import com.example.model.AiPersona
import com.example.model.SiteCategory
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout

private const val TAG = "SiteAiRepository"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val ASSISTANT_TIMEOUT_MS = 20_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

private const val BUILDER_SYSTEM_PROMPT = """
You are SiteForge, an elite front-end web architect.
Generate a COMPLETE, visually stunning, mobile-first responsive single-file HTML document.

STRICT OUTPUT RULES:
- Output ONLY raw HTML starting with <!DOCTYPE html> and ending with </html>.
- Do NOT wrap output in markdown code fences or add explanatory text.
- Put ALL CSS inside <style> and ALL JavaScript inside <script>.
- Do NOT load external third-party scripts, fonts, or fragile external image URLs. Use crisp inline SVG illustrations, CSS gradients, geometric patterns, and system font stacks so the page renders instantaneously everywhere.
- Make every button, tab, pricing toggle, FAQ accordion, or contact form genuinely interactive using clean vanilla JavaScript (with inline feedback banners/toasts, no alert()).
- Ensure high contrast, generous spacing, smooth mobile layout (max-width containers, flex/grid), modern typography, and a clean cohesive color palette tailored to the brand.
- Leave bottom-right space clear (padding-bottom: 84px on footer) because a floating AI Assistant widget will be auto-attached there.
- Never include inline API keys or fake backend credentials.
"""

class SiteAiRepository {
    private fun createBuilderModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            systemInstruction = content { text(BUILDER_SYSTEM_PROMPT) },
            generationConfig = generationConfig {
                maxOutputTokens = 16384
                temperature = 0.7f
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private val primaryBuilderModel by lazy {
        // gemini-4-hydrogen defaults to HIGH thinking and rejects MINIMAL with HTTP 400.
        createBuilderModel("gemini-4-hydrogen", ThinkingLevel.LOW)
    }

    private val fallbackBuilderModel by lazy {
        createBuilderModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL)
    }

    private val assistantModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                maxOutputTokens = 1024
                temperature = 0.6f
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            }
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { it in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryBuilderModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackBuilderModel) }
    }

    suspend fun generateWebsiteHtml(
        prompt: String,
        category: SiteCategory,
        aiEnabled: Boolean,
        persona: AiPersona,
        onProgress: (chars: Int) -> Unit
    ): String {
        val aiNote = if (aiEnabled) {
            "Also mention in the hero or features section that this site includes a built-in free ${persona.label} assistant visitors can chat with using the floating button in the bottom-right corner."
        } else {
            "Keep the footer clean without referencing a chat widget."
        }
        val fullPrompt = """
            Build a complete, high-craft single-file HTML website.
            Category: ${category.label} (${category.shortDescription})
            User request: ${prompt.trim()}
            $aiNote
            Remember: raw HTML only, starting with <!DOCTYPE html>.
        """.trimIndent()

        val rawOutput = runWithFallback { model ->
            val buffer = StringBuilder()
            model.generateContentStream(fullPrompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                    onProgress(buffer.length)
                }
            }
            buffer.toString()
        }

        if (rawOutput.isBlank()) {
            throw IllegalStateException("AI returned an empty website response. Please try again.")
        }
        return SiteHtmlBuilder.cleanGeneratedHtml(rawOutput)
    }

    suspend fun refineWebsiteHtml(
        currentHtml: String,
        refinementRequest: String,
        aiEnabled: Boolean,
        persona: AiPersona,
        onProgress: (chars: Int) -> Unit
    ): String {
        val stripped = SiteHtmlBuilder.stripInjectedAiWidget(currentHtml).take(45_000)
        val fullPrompt = """
            Update the existing HTML website according to the user's change request.
            Preserve the overall quality, interactivity, mobile responsiveness, and single-file format.
            ${if (aiEnabled) "Keep bottom-right padding clear for the auto-attached ${persona.label} chat widget." else ""}
            Return ONLY the updated raw HTML starting with <!DOCTYPE html>.

            CHANGE REQUEST:
            ${refinementRequest.trim()}

            CURRENT HTML:
            $stripped
        """.trimIndent()

        val rawOutput = runWithFallback { model ->
            val buffer = StringBuilder()
            model.generateContentStream(fullPrompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                    onProgress(buffer.length)
                }
            }
            buffer.toString()
        }

        if (rawOutput.isBlank()) {
            throw IllegalStateException("AI returned an empty update. Please try again.")
        }
        return SiteHtmlBuilder.cleanGeneratedHtml(rawOutput)
    }

    suspend fun askEmbeddedSiteAi(
        siteTitle: String,
        siteSummary: String,
        htmlSnippet: String,
        persona: AiPersona,
        visitorQuestion: String
    ): String {
        val safeQuestion = visitorQuestion.trim().take(400)
        require(safeQuestion.isNotBlank()) { "Please enter a question." }

        val plainContext = htmlSnippet
            .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<[^>]+>"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(3500)

        val prompt = """
            You are ${persona.systemBehavior} embedded inside the website "$siteTitle".
            Site description: ${siteSummary.take(240)}
            Visible site content excerpt:
            $plainContext

            Answer the visitor's question directly in 1 to 3 short, friendly, helpful sentences. Do not use markdown asterisks.
            Visitor question: $safeQuestion
        """.trimIndent()

        val response = withTimeout(ASSISTANT_TIMEOUT_MS) {
            assistantModel.generateContent(prompt)
        }
        val text = response.text?.trim()
        if (text.isNullOrBlank()) {
            throw IllegalStateException("Assistant couldn't reply right now. Please retry.")
        }
        return text
    }
}
