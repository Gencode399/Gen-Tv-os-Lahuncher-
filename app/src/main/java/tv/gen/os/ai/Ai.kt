package tv.gen.os.ai

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import tv.gen.os.cinema.Http
import tv.gen.os.core.Os
import tv.gen.os.system.Secrets
import tv.gen.os.widgets.WidgetSpec
import java.io.IOException

/**
 * The user's own AI provider, connected from the phone (or the TV's settings): any endpoint
 * that speaks the OpenAI API shape. The key is sealed with the Android Keystore and never
 * leaves the device except to that provider. Its one job here is making widgets — from a
 * sentence and, when the user brings one, a picture — and choosing a real data API for a
 * widget that needs to show something live.
 */
object Ai {

    data class Config(val baseUrl: String = "", val model: String = "", val key: String = "") {
        val ready get() = baseUrl.isNotBlank() && model.isNotBlank()
        fun endpoint(path: String): String = baseUrl.trimEnd('/') + path
    }

    val PRESETS = listOf(
        Triple("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"),
        Triple("OpenRouter", "https://openrouter.ai/api/v1", "openai/gpt-4o-mini"),
        Triple("Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile"),
        Triple("Ollama (local)", "http://localhost:11434/v1", "llama3.1"),
    )

    private const val PREFS = "gen-ai"

    fun config(ctx: Context): Config {
        val p = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val sealed = p.getString("key", "").orEmpty()
        val key = when {
            sealed.startsWith("plain:") -> sealed.removePrefix("plain:")
            sealed.isNotEmpty() -> Secrets.open(sealed) ?: ""
            else -> ""
        }
        return Config(p.getString("base", "").orEmpty(), p.getString("model", "").orEmpty(), key)
    }

    fun save(ctx: Context, cfg: Config) {
        val sealed = if (cfg.key.isEmpty()) "" else runCatching { Secrets.seal(cfg.key) }.getOrNull()
        val stored = when {
            cfg.key.isEmpty() -> ""
            sealed != null -> sealed
            else -> "plain:" + cfg.key
        }
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("base", cfg.baseUrl.trim())
            .putString("model", cfg.model.trim())
            .putString("key", stored)
            .apply()
    }

    private fun auth(cfg: Config): Map<String, String> =
        if (cfg.key.isEmpty()) emptyMap() else mapOf("Authorization" to "Bearer ${cfg.key}")

    /** GET {base}/models — the lightest proof that address, model list and key agree. */
    fun test(ctx: Context, done: (Result<Unit>) -> Unit) {
        val cfg = config(ctx)
        Os.async({
            if (!cfg.ready) throw IOException("AI provider is not configured")
            Http.send("GET", cfg.endpoint("/models"), auth(cfg), null, patience = 20_000)
            Unit
        }, done)
    }

    private const val SYSTEM = """You build one home-screen widget for Gen TV OS. The user describes what they want, and may attach an image their widget should be built around. Reply with ONLY one JSON object, no prose, no code fences, with exactly these fields:
{"kind":"ai","title":"short title, max 40 chars","subtitle":"one supporting line, max 120 chars","accent":"hex color like #5AC8FA or empty","imageUrl":"a direct image URL if the widget needs one, else empty","dataUrl":"a real public JSON API URL that gives this widget live data, else empty","dataHeader":"optional 'Header: value' the API needs, else empty","valuePath":"dotted path in that JSON for the main value, e.g. current.temperature_2m or items.0.title, else empty","labelPath":"dotted path for the supporting line, else empty","city":"city name if place-based, else empty","lat":0.0,"lon":0.0}
Rules: prefer free APIs that need no key (Open-Meteo api.open-meteo.com, CoinGecko, OpenLibrary, Wikipedia, RSS feeds). If the topic needs live data, dataUrl and valuePath must point at that data — verify the path against the API's known shape. If the user attached an image, leave imageUrl empty (the app keeps the user's picture) and base the colors and text on it. Never invent a secret: no API keys anywhere."""

    /**
     * Asks the configured AI for a widget. [imageB64] is a JPEG the user chose; when given,
     * the model sees it (vision) and the widget keeps the picture itself.
     */
    fun generateWidget(ctx: Context, prompt: String, imageB64: String?, done: (Result<WidgetSpec>) -> Unit) {
        val cfg = config(ctx)
        Os.async({
            if (!cfg.ready) throw IOException("AI provider is not configured")
            val content: Any = if (imageB64.isNullOrEmpty()) {
                prompt
            } else {
                JSONArray()
                    .put(JSONObject().put("type", "text").put("text", prompt))
                    .put(JSONObject().put("type", "image_url")
                        .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$imageB64")))
            }
            val body = JSONObject()
                .put("model", cfg.model)
                .put("temperature", 0.7)
                .put("messages", JSONArray()
                    .put(JSONObject().put("role", "system").put("content", SYSTEM))
                    .put(JSONObject().put("role", "user").put("content", content)))
                .toString()
            val reply = Http.send("POST", cfg.endpoint("/chat/completions"), auth(cfg) + ("Content-Type" to "application/json"), body, patience = 120_000)
            val text = JSONObject(reply).getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").optString("content")
            val open = text.indexOf('{')
            val close = text.lastIndexOf('}')
            if (open < 0 || close <= open) throw IOException("AI did not answer with a widget")
            val obj = JSONObject(text.substring(open, close + 1))
            obj.put("id", WidgetSpec.freshId())
            obj.put("kind", "ai")
            WidgetSpec.fromJson(obj) ?: throw IOException("AI widget was not usable")
        }, done)
    }

    /** A JPEG (max dimension [maxPx]) as base64, for handing a chosen picture to a vision model. */
    fun jpegBase64(bytes: ByteArray, maxPx: Int = 1024): String? = runCatching {
        // Sample first so a 12-megapixel camera photo never decodes whole into memory.
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        var w = bounds.outWidth
        var h = bounds.outHeight
        while (w / 2 >= maxPx * 2 && h / 2 >= maxPx * 2 && w > 0 && h > 0) {
            w /= 2; h /= 2; sample *= 2
        }
        val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        val scale = maxPx.toFloat() / maxOf(bmp.width, bmp.height).coerceAtLeast(1)
        val sized = if (scale < 1f) {
            android.graphics.Bitmap.createScaledBitmap(
                bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true)
        } else bmp
        val out = java.io.ByteArrayOutputStream()
        sized.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, out)
        if (sized !== bmp) sized.recycle()
        bmp.recycle()
        Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }.getOrNull()
}
