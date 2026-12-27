package com.example.data

import com.example.model.AiPersona
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Locale

object SiteHtmlBuilder {
    private const val MAX_HTML_LENGTH = 680_000
    private val random = SecureRandom()
    private val SLUG_CHARS = "abcdefghijklmnopqrstuvwxyz0123456789"
    private const val WIDGET_START_MARKER = "<!-- SITEFORGE_AI_WIDGET_START -->"
    private const val WIDGET_END_MARKER = "<!-- SITEFORGE_AI_WIDGET_END -->"

    fun generateSlug(title: String): String {
        val base = title
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(40)
            .ifBlank { "my-site" }
        val suffix = buildString(4) {
            repeat(4) {
                append(SLUG_CHARS[random.nextInt(SLUG_CHARS.length)])
            }
        }
        return "$base-$suffix".take(64).trimEnd('-')
    }

    fun extractSlugFromInput(raw: String): String? {
        val cleaned = raw.trim()
        if (cleaned.isEmpty()) return null
        val slugCandidate = when {
            cleaned.contains("siteforge://site/", ignoreCase = true) ->
                cleaned.substringAfter("siteforge://site/").substringBefore('?').substringBefore('#').trim('/')
            cleaned.contains("/s/", ignoreCase = true) ->
                cleaned.substringAfter("/s/").substringBefore('?').substringBefore('#').trim('/')
            else -> cleaned
        }.lowercase(Locale.ROOT)
        return slugCandidate.takeIf {
            it.length in 3..64 && it.matches(Regex("^[a-z0-9\\-]+$"))
        }
    }

    fun buildShareUri(slug: String): String = "siteforge://site/$slug"

    fun cleanGeneratedHtml(raw: String): String {
        var text = raw.trim()
        val fenceRegex = Regex("^```(?:html|HTML)?\\s*\\n([\\s\\S]*?)\\n```\\s*$")
        fenceRegex.find(text)?.let { match ->
            text = match.groupValues[1].trim()
        }
        // If there is prose before <!DOCTYPE or <html, slice from document start.
        val doctypeIdx = text.indexOf("<!DOCTYPE", ignoreCase = true)
        val htmlIdx = text.indexOf("<html", ignoreCase = true)
        val startIdx = when {
            doctypeIdx >= 0 -> doctypeIdx
            htmlIdx >= 0 -> htmlIdx
            else -> -1
        }
        if (startIdx > 0) {
            text = text.substring(startIdx).trim()
        }
        val endHtmlIdx = text.lastIndexOf("</html>", ignoreCase = true)
        if (endHtmlIdx > 0 && endHtmlIdx + 7 < text.length) {
            text = text.substring(0, endHtmlIdx + 7).trim()
        }
        if (!text.contains("<html", ignoreCase = true)) {
            text = """
                <!DOCTYPE html>
                <html lang="en">
                <head>
                  <meta charset="UTF-8" />
                  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                  <title>SiteForge Website</title>
                </head>
                <body>
                $text
                </body>
                </html>
            """.trimIndent()
        }
        return text.take(MAX_HTML_LENGTH)
    }

    fun inferTitleFromHtml(html: String, fallbackPrompt: String): String {
        val titleMatch = Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE).find(html)
        val parsed = titleMatch?.groupValues?.getOrNull(1)
            ?.replace(Regex("<[^>]+>"), "")
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
        if (!parsed.isNullOrBlank()) {
            return parsed.take(80)
        }
        val words = fallbackPrompt
            .replace(Regex("[^a-zA-Z0-9\\s]"), " ")
            .trim()
            .split(Regex("\\s+"))
            .filter { it.length > 2 }
            .take(4)
        return words.joinToString(" ").ifBlank { "Untitled Site" }.take(80)
    }

    fun buildSummaryFromPrompt(prompt: String): String =
        prompt.replace(Regex("\\s+"), " ").trim().take(220)

    /**
     * Strips any previously injected SiteForge AI widget block before reinjecting or refining.
     */
    fun stripInjectedAiWidget(html: String): String {
        val start = html.indexOf(WIDGET_START_MARKER)
        val end = html.indexOf(WIDGET_END_MARKER)
        return if (start in 0 until end) {
            (html.substring(0, start) + html.substring(end + WIDGET_END_MARKER.length)).trim()
        } else {
            html
        }
    }

    /**
     * Returns HTML ready for live preview or export with the built-in free AI assistant widget
     * cleanly injected when [aiEnabled] is true.
     */
    fun prepareSiteHtml(
        rawHtml: String,
        aiEnabled: Boolean,
        persona: AiPersona,
        greeting: String
    ): String {
        val stripped = stripInjectedAiWidget(rawHtml)
        if (!aiEnabled) return stripped.take(MAX_HTML_LENGTH)

        val safeGreeting = JSONObject.quote(
            greeting.trim().ifBlank { persona.defaultGreeting }.take(240)
        )
        val safeLabel = htmlEscape(persona.label)
        val widgetSnippet = """
$WIDGET_START_MARKER
<style>
  #sf-ai-fab {
    position: fixed;
    right: 16px;
    bottom: 16px;
    z-index: 2147483000;
    display: flex;
    align-items: center;
    gap: 8px;
    padding: 12px 18px;
    border-radius: 999px;
    border: 1px solid rgba(34,211,238,0.45);
    background: linear-gradient(135deg, #0b1528 0%, #1b2448 100%);
    color: #f8fafc;
    font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
    font-size: 13px;
    font-weight: 600;
    box-shadow: 0 12px 30px rgba(0,0,0,0.45), 0 0 0 1px rgba(129,140,248,0.2);
    cursor: pointer;
    transition: transform 0.18s ease, box-shadow 0.18s ease;
  }
  #sf-ai-fab:active { transform: scale(0.96); }
  #sf-ai-dot {
    width: 9px;
    height: 9px;
    border-radius: 50%;
    background: #22d3ee;
    box-shadow: 0 0 10px #22d3ee;
  }
  #sf-ai-panel {
    position: fixed;
    right: 12px;
    left: 12px;
    bottom: 72px;
    max-width: 360px;
    margin-left: auto;
    height: 360px;
    max-height: 65vh;
    z-index: 2147483001;
    display: none;
    flex-direction: column;
    border-radius: 20px;
    overflow: hidden;
    background: #0d1424;
    border: 1px solid rgba(129,140,248,0.35);
    box-shadow: 0 24px 55px rgba(0,0,0,0.62);
    font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
  }
  #sf-ai-panel.open { display: flex; }
  #sf-ai-header {
    padding: 12px 14px;
    display: flex;
    align-items: center;
    justify-content: space-between;
    background: linear-gradient(135deg, rgba(34,211,238,0.16), rgba(129,140,248,0.16));
    border-bottom: 1px solid rgba(148,163,184,0.18);
    color: #f8fafc;
    font-size: 13px;
    font-weight: 700;
  }
  #sf-ai-badge {
    font-size: 10px;
    font-weight: 600;
    padding: 2px 8px;
    border-radius: 999px;
    background: rgba(34,211,238,0.18);
    color: #67e8f9;
    margin-left: 6px;
  }
  #sf-ai-close {
    border: none;
    background: rgba(255,255,255,0.08);
    color: #e2e8f0;
    width: 30px;
    height: 30px;
    border-radius: 50%;
    font-size: 16px;
    cursor: pointer;
  }
  #sf-ai-messages {
    flex: 1;
    overflow-y: auto;
    padding: 12px;
    display: flex;
    flex-direction: column;
    gap: 8px;
  }
  .sf-msg {
    padding: 9px 12px;
    border-radius: 14px;
    font-size: 13px;
    line-height: 1.45;
    max-width: 88%;
    word-wrap: break-word;
    white-space: pre-wrap;
  }
  .sf-msg-ai {
    align-self: flex-start;
    background: #1a243d;
    color: #e2e8f0;
    border: 1px solid rgba(148,163,184,0.16);
  }
  .sf-msg-user {
    align-self: flex-end;
    background: linear-gradient(135deg, #22d3ee, #818cf8);
    color: #090d16;
    font-weight: 500;
  }
  #sf-ai-form {
    display: flex;
    gap: 8px;
    padding: 10px;
    border-top: 1px solid rgba(148,163,184,0.18);
    background: #0a101d;
  }
  #sf-ai-input {
    flex: 1;
    border-radius: 999px;
    border: 1px solid rgba(148,163,184,0.28);
    background: #141d31;
    color: #f8fafc;
    padding: 9px 14px;
    font-size: 13px;
    outline: none;
  }
  #sf-ai-send {
    border: none;
    border-radius: 999px;
    padding: 9px 16px;
    background: #22d3ee;
    color: #090d16;
    font-size: 13px;
    font-weight: 700;
    cursor: pointer;
  }
  #sf-ai-send:disabled { opacity: 0.5; cursor: not-allowed; }
</style>
<div id="sf-ai-panel" role="dialog" aria-label="$safeLabel Assistant">
  <div id="sf-ai-header">
    <div><span>$safeLabel</span><span id="sf-ai-badge">Free AI</span></div>
    <button id="sf-ai-close" type="button" aria-label="Close AI chat">&times;</button>
  </div>
  <div id="sf-ai-messages"></div>
  <form id="sf-ai-form">
    <input id="sf-ai-input" type="text" placeholder="Ask anything..." maxlength="400" autocomplete="off" />
    <button id="sf-ai-send" type="submit">Send</button>
  </form>
</div>
<button id="sf-ai-fab" type="button" aria-label="Open $safeLabel">
  <span id="sf-ai-dot"></span>
  <span>Ask $safeLabel</span>
</button>
<script>
(function() {
  var panel = document.getElementById('sf-ai-panel');
  var fab = document.getElementById('sf-ai-fab');
  var closeBtn = document.getElementById('sf-ai-close');
  var form = document.getElementById('sf-ai-form');
  var input = document.getElementById('sf-ai-input');
  var sendBtn = document.getElementById('sf-ai-send');
  var messages = document.getElementById('sf-ai-messages');
  var pendingNode = null;

  function appendMsg(text, role) {
    var div = document.createElement('div');
    div.className = 'sf-msg ' + (role === 'user' ? 'sf-msg-user' : 'sf-msg-ai');
    div.textContent = text;
    messages.appendChild(div);
    messages.scrollTop = messages.scrollHeight;
    return div;
  }

  appendMsg($safeGreeting, 'ai');

  fab.addEventListener('click', function() {
    panel.classList.toggle('open');
    if (panel.classList.contains('open')) input.focus();
  });
  closeBtn.addEventListener('click', function() {
    panel.classList.remove('open');
  });

  window.__siteForgeAiReply = function(replyText, isError) {
    sendBtn.disabled = false;
    input.disabled = false;
    if (pendingNode) {
      pendingNode.textContent = replyText;
      if (isError) pendingNode.style.borderColor = 'rgba(251,113,133,0.6)';
      pendingNode = null;
    } else {
      appendMsg(replyText, 'ai');
    }
    messages.scrollTop = messages.scrollHeight;
  };

  form.addEventListener('submit', function(e) {
    e.preventDefault();
    var q = (input.value || '').trim();
    if (!q || sendBtn.disabled) return;
    input.value = '';
    appendMsg(q, 'user');
    sendBtn.disabled = true;
    input.disabled = true;
    pendingNode = appendMsg('Thinking...', 'ai');
    if (window.SiteForgeBridge && typeof window.SiteForgeBridge.askSiteAi === 'function') {
      window.SiteForgeBridge.askSiteAi(q);
    } else {
      window.__siteForgeAiReply('Open this site inside SiteForge to chat live with the built-in AI assistant.', false);
    }
  });
})();
</script>
$WIDGET_END_MARKER
        """.trimIndent()

        val bodyCloseIdx = stripped.lastIndexOf("</body>", ignoreCase = true)
        val result = if (bodyCloseIdx >= 0) {
            stripped.substring(0, bodyCloseIdx) + "\n" + widgetSnippet + "\n" + stripped.substring(bodyCloseIdx)
        } else {
            stripped + "\n" + widgetSnippet
        }
        return result.take(MAX_HTML_LENGTH)
    }

    private fun htmlEscape(raw: String): String =
        raw.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")
}
