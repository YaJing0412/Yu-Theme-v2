package com.yutheme.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * wcx / cherrywechat 目录式主题包 → 内部 .hctheme.zip 兼容转换。
 *
 * 源格式（wcx Themes.kt）：`<id>/manifest.json + colors.json + strings.json + home/ chat/ chat/bubbles/ ...`
 * 转换后：theme.json（tokens 从 colors.json 映射 + 壁纸/气泡资产）+ assets/。
 * 识别不了的图片/文案直接忽略，保证能导入并套用壁纸与气泡。
 */
object WcxThemeImporter {
    private const val MAX_IN_TOTAL = 24 * 1024 * 1024
    private const val MAX_IN_SINGLE = 6 * 1024 * 1024
    private const val MAX_OUT = 580 * 1024

    fun fromZip(raw: ByteArray): ByteArray? {
        val files = LinkedHashMap<String, ByteArray>()
        try {
            var total = 0
            ZipInputStream(ByteArrayInputStream(raw)).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (e.isDirectory) continue
                    val name = e.name.replace('\\', '/').trimStart('/')
                    if (name.contains("..")) continue
                    val data = readLimited(zip, MAX_IN_SINGLE) ?: continue
                    total += data.size
                    if (total > MAX_IN_TOTAL) return null
                    files[name] = data
                }
            }
        } catch (_: Throwable) {
            return null
        }
        if (files.isEmpty()) return null
        val manifestPath = files.keys
            .filter { it == "manifest.json" || it.endsWith("/manifest.json") }
            .minByOrNull { it.count { c -> c == '/' } } ?: return null
        val prefix = manifestPath.removeSuffix("manifest.json")
        val manifest = runCatching { JSONObject(String(files.getValue(manifestPath), Charsets.UTF_8)) }.getOrNull() ?: return null

        val folder = prefix.trimEnd('/').substringAfterLast('/')
        val name = manifest.optString("name", "").trim().ifEmpty { folder.ifEmpty { "wcx 主题" } }
        val author = manifest.optString("author", "").trim()
        val version = manifest.optString("version", "1.0").trim().ifEmpty { "1.0" }
        val desc = manifest.optString("description", "").trim()
        val id = "wcx-" + hashId(name + "|" + author)

        // 1. colors.json → tokens
        val tokens = JSONObject()
        files[prefix + "colors.json"]?.let { data ->
            val colors = runCatching { JSONObject(String(data, Charsets.UTF_8)) }.getOrNull()
            if (colors != null) {
                val keys = colors.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val color = parseColor(colors.opt(k)) ?: continue
                    val low = k.lowercase(Locale.US)
                    when {
                        ("bubble" in low || "气泡" in low) && (low.contains("out") || low.contains("right") || low.contains("self") || low.contains("mine")) ->
                            if (!tokens.has("bubbleOut")) tokens.put("bubbleOut", hex(color))
                        ("bubble" in low || "气泡" in low) && (low.contains("in") || low.contains("left") || low.contains("other")) ->
                            if (!tokens.has("bubbleIn")) tokens.put("bubbleIn", hex(color))
                        low.contains("accent") || low.contains("primary") || low.contains("theme") ->
                            if (!tokens.has("accent")) tokens.put("accent", hex(color))
                        low.contains("textprimary") || low == "text" || low.contains("main_text") ->
                            if (!tokens.has("textPrimary")) tokens.put("textPrimary", hex(color))
                        low.contains("textsecondary") || low.contains("sub_text") ->
                            if (!tokens.has("textSecondary")) tokens.put("textSecondary", hex(color))
                        low.contains("bg") || low.contains("background") ->
                            if (!tokens.has("backdropFallback")) tokens.put("backdropFallback", hex(color))
                    }
                }
            }
        }

        // 2. 图片资产
        val assets = JSONObject()
        val outFiles = LinkedHashMap<String, ByteArray>()

        val bgPath = files.keys.filter { p ->
            if (!p.startsWith(prefix)) return@filter false
            val rel = p.removePrefix(prefix).lowercase(Locale.US)
            (rel.startsWith("home/") || rel.startsWith("chat/") || !rel.contains('/')) &&
                (rel.endsWith("background.png") || rel.endsWith("background.jpg") || rel.endsWith("background.jpeg") ||
                    rel.endsWith("background.webp") || rel.matches(Regex(".*/(bg|chat_bg)\\.(png|jpg|jpeg|webp)")))
        }.minByOrNull { files.getValue(it).size }

        var bgBytes: ByteArray? = null
        if (bgPath != null) {
            val jpg = shrinkToJpeg(files.getValue(bgPath), 720, 82)
            if (jpg != null && jpg.size <= 400 * 1024) {
                bgBytes = jpg
                outFiles["backgrounds/chat_bg.jpg"] = jpg
                assets.put("chatBackground", "backgrounds/chat_bg.jpg")
            }
        }

        // 气泡：chat/bubbles 下或文件名含 bubble 的 png
        val bubbleCandidates = files.keys.filter { p ->
            if (!p.startsWith(prefix)) return@filter false
            val rel = p.removePrefix(prefix).lowercase(Locale.US)
            rel.endsWith(".png") && (rel.contains("bubbles/") || rel.contains("bubble")) &&
                files.getValue(p).size in 1..(180 * 1024)
        }.sortedBy { files.getValue(it).size }

        fun pickBubble(keys: List<String>): String? =
            bubbleCandidates.firstOrNull { p -> keys.any { p.lowercase(Locale.US).contains(it) } }
        val inKey = pickBubble(listOf("left", "bubble_in", "in_bubble", "other", "receive"))
            ?: bubbleCandidates.getOrNull(0)
        val outKey = pickBubble(listOf("right", "bubble_out", "out_bubble", "self", "send", "mine"))
            ?: bubbleCandidates.firstOrNull { it != inKey }

        val bubbles = JSONObject()
        inKey?.let { p ->
            outFiles["bubbles/bubble_in.png"] = files.getValue(p)
            bubbles.put("in", JSONObject().put("image", "bubbles/bubble_in.png"))
        }
        outKey?.let { p ->
            outFiles["bubbles/bubble_out.png"] = files.getValue(p)
            bubbles.put("out", JSONObject().put("image", "bubbles/bubble_out.png"))
        }
        if (bubbles.length() > 0) assets.put("bubbles", bubbles)

        val theme = JSONObject().apply {
            put("format", "HchatTheme")
            put("schemaVersion", 1)
            put("id", id)
            put("name", name)
            put("version", version)
            put("appearance", "light")
            put("author", author.ifEmpty { "wcx" })
            put("description", ("由 wcx 目录式主题包导入：$desc").trim().take(180))
            put("tags", JSONArray().put("wcx").put("imported"))
            put("tokens", tokens)
            put("assets", assets)
        }
        var zip = buildZip(theme.toString().toByteArray(Charsets.UTF_8), outFiles)
        if (zip.size > MAX_OUT && bgBytes != null) {
            // 超限：降质重压壁纸
            val smaller = shrinkToJpeg(files.getValue(bgPath!!), 540, 68)
            if (smaller != null) {
                outFiles["backgrounds/chat_bg.jpg"] = smaller
                zip = buildZip(theme.toString().toByteArray(Charsets.UTF_8), outFiles)
            }
        }
        return if (zip.size <= MAX_OUT) zip else null
    }

    private fun readLimited(input: ZipInputStream, limit: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (out.size() + n > limit) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun buildZip(themeJson: ByteArray, files: Map<String, ByteArray>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            z.putNextEntry(ZipEntry("theme.json"))
            z.write(themeJson)
            z.closeEntry()
            for ((name, data) in files) {
                z.putNextEntry(ZipEntry("assets/$name"))
                z.write(data)
                z.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    private fun shrinkToJpeg(bytes: ByteArray, maxW: Int, quality: Int): ByteArray? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / sample > maxW * 2) sample *= 2
            val bmp = BitmapFactory.decodeByteArray(
                bytes, 0, bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
            ) ?: return null
            val scaled = if (bmp.width > maxW) {
                val h = (bmp.height * (maxW.toFloat() / bmp.width)).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(bmp, maxW, h, true)
            } else bmp
            val bos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, bos)
            bos.toByteArray()
        }.getOrNull()
    }

    private fun parseColor(raw: Any?): Int? {
        if (raw == null) return null
        if (raw is Number) {
            val v = raw.toLong()
            return if (v <= 0xFFFFFFL) (0xFF000000L or v).toInt() else v.toInt()
        }
        val s = raw.toString().trim().removePrefix("#")
        return try {
            when (s.length) {
                6 -> (0xFF000000L or s.toLong(16)).toInt()
                8 -> s.toLong(16).toInt()
                3 -> {
                    val r = s[0].digitToInt(16) * 17
                    val g = s[1].digitToInt(16) * 17
                    val b = s[2].digitToInt(16) * 17
                    android.graphics.Color.rgb(r, g, b)
                }
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun hex(color: Int): String = String.format(Locale.US, "#%08X", color)

    private fun hashId(s: String): String {
        var h = 0x811c9dc5.toInt()
        for (ch in s) {
            h = h xor ch.code
            h *= 0x01000193
        }
        return Integer.toHexString(h and 0x7fffffff).padStart(8, '0')
    }
}
