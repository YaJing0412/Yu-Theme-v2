package com.yutheme.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.yutheme.contract.BridgeProtocol
import com.yutheme.contract.EffectFlags
import com.yutheme.theme.AuroraBuiltin
import com.yutheme.theme.Theme
import com.yutheme.theme.ThemeDefaults
import com.yutheme.theme.ThemePack
import java.io.File

/**
 * v2 主题仓库 / 配置存储（模块 App 进程侧）。
 *
 * - 配置：启用开关 + 当前主题 id + 效果开关位掩码（EffectFlags）存模块 SharedPreferences；
 * - 内置主题：只有 Aurora（assets/themes/aurora.hctheme.zip + [AuroraBuiltin] 字节兜底）；
 * - 已导入主题：filesDir/themes/<id>.hctheme.zip；
 * - 免导入热目录：/sdcard/Android/data/com.yutheme/files/themes/；
 * - 云端下发：通过 [ThemeCloud] 预留（默认未接入，列表为空）；
 * - 收藏 / 点赞：本地 prefs 存 id 集合；订单记录：云端接入前为空。
 */
object ThemeStore {
    private const val PREFS = "yutheme_config"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_THEME_ID = "themeId"
    private const val KEY_EFFECTS = "effects"
    private const val KEY_ANIM_SPEED = "animationSpeed"
    private const val KEY_WP_OPACITY = "wallpaperOpacity"
    private const val KEY_FAVS = "fav_ids"
    private const val KEY_LIKES = "like_ids"
    const val BUILTIN_ID = BridgeProtocol.BUILTIN_THEME_ID
    private const val ASSET_DIR = "themes"
    private const val ZIP_SUFFIX = ".hctheme.zip"

    data class ThemeInfo(
        val id: String,
        val name: String,
        val version: String,
        val description: String,
        val author: String,
        val builtin: Boolean,
        val accent: Int,
        val bubbleOut: Int,
        val background: Int,
        val tags: List<String> = emptyList(),
        val favorite: Boolean = false,
        val liked: Boolean = false,
        val updateAvailable: Boolean = false,
        val preview: Bitmap? = null,
        /** true = 来自微信热目录（App 读不到包体，只显示名称；选中后微信侧即改即看）。 */
        val hot: Boolean = false
    )

    data class ImportResult(val ok: Boolean, val message: String, val id: String? = null)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 默认不应用主题：首次安装微信保持原生界面，用户在主题页选择主题后自动启用。 */
    fun isEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_ENABLED, false)

    fun setEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_ENABLED, enabled).apply()
        AppLog.i("config", if (enabled) "模块总开关：开" else "模块总开关：关")
        notifyWeChat(ctx)
    }

    fun selectedId(ctx: Context): String = prefs(ctx).getString(KEY_THEME_ID, BUILTIN_ID) ?: BUILTIN_ID

    fun select(ctx: Context, id: String) {
        prefs(ctx).edit().putString(KEY_THEME_ID, id).apply()
        // 用户显式选择主题 = 要应用它：自动打开主题引擎总开关
        if (!isEnabled(ctx)) {
            prefs(ctx).edit().putBoolean(KEY_ENABLED, true).apply()
            AppLog.i("config", "选择主题自动启用引擎")
        }
        AppLog.i("theme", "切换主题 → $id")
        notifyWeChat(ctx)
    }

    /** 主动把当前配置再推一次（外部热目录更新后强制微信进程重读）。 */
    fun refresh(ctx: Context) {
        notifyWeChat(ctx)
    }

    // ── 效果开关 ──────────────────────────────────────────────

    fun effects(ctx: Context): Long = prefs(ctx).getLong(KEY_EFFECTS, EffectFlags.DEFAULT)

    fun setEffects(ctx: Context, value: Long) {
        prefs(ctx).edit().putLong(KEY_EFFECTS, value).apply()
        notifyWeChat(ctx)
    }

    fun setEffect(ctx: Context, mask: Long, on: Boolean) {
        val old = effects(ctx)
        val next = if (on) old or mask else old and mask.inv()
        if (next == old) return
        setEffects(ctx, next)
    }

    fun resetEffects(ctx: Context) {
        setEffects(ctx, EffectFlags.DEFAULT)
        AppLog.i("effects", "恢复默认效果开关")
    }

    /** 软件内写入的动效速度覆盖值（倍率）；<=0 表示未覆盖、跟随主题包 `animationSpeed` token。 */
    fun animationSpeedOverride(ctx: Context): Float = prefs(ctx).getFloat(KEY_ANIM_SPEED, 0f)

    /** 设置动效速度覆盖（倍率，1=原速，建议 0.5~2.0）；传 <=0 清除覆盖、回到跟随主题包。实时生效。 */
    fun setAnimationSpeed(ctx: Context, speed: Float) {
        prefs(ctx).edit().putFloat(KEY_ANIM_SPEED, speed).apply()
        notifyWeChat(ctx)
    }

    /** 软件内写入的壁纸悬浮层不透明度覆盖值（0.05~1.0）；<=0 表示未覆盖、跟随主题包 `wallpaperOverlayOpacity` token。 */
    fun wallpaperOpacityOverride(ctx: Context): Float = prefs(ctx).getFloat(KEY_WP_OPACITY, 0f)

    /** 设置壁纸悬浮层不透明度覆盖（0.05~1.0）；传 <=0 清除覆盖、回到跟随主题包。实时生效。 */
    /** 设置壁纸悬浮层不透明度覆盖；传 <=0 清除覆盖、回到跟随主题包。上限 0.70：蒙版过浓会盖住微信内容。 */
    fun setWallpaperOpacity(ctx: Context, opacity: Float) {
        val v = if (opacity > 0f) opacity.coerceIn(0.05f, 0.70f) else opacity
        prefs(ctx).edit().putFloat(KEY_WP_OPACITY, v).apply()
        notifyWeChat(ctx)
    }

    /** 当前实际生效的壁纸悬浮层不透明度（覆盖值优先，否则读当前主题包 token，再回落 0.40）。 */
    fun effectiveWallpaperOpacity(ctx: Context): Float {
        val override = wallpaperOpacityOverride(ctx)
        if (override > 0f) return override.coerceIn(0.05f, 0.70f)
        val raw = runCatching {
            ThemePack.parse(readThemeBytes(ctx, selectedId(ctx)) ?: ByteArray(0))
                ?.toTheme()?.number("wallpaperOverlayOpacity", 0.40f)
        }.getOrNull() ?: 0.40f
        return raw.coerceIn(0.05f, 0.70f)
    }

    /** 当前实际生效的动效速度（覆盖值优先，否则读当前主题包 token，再回落 1.0）。 */
    fun effectiveAnimationSpeed(ctx: Context): Float {
        val override = animationSpeedOverride(ctx)
        val raw = if (override > 0f) override else {
            runCatching {
                ThemePack.parse(readThemeBytes(ctx, selectedId(ctx)) ?: ByteArray(0))
                    ?.toTheme()?.number("animationSpeed", com.yutheme.theme.ThemeDefaults.ANIMATION_SPEED)
            }.getOrNull() ?: com.yutheme.theme.ThemeDefaults.ANIMATION_SPEED
        }
        return if (raw.isFinite() && raw > 0f) raw.coerceIn(
            com.yutheme.theme.ThemeDefaults.ANIMATION_SPEED_MIN,
            com.yutheme.theme.ThemeDefaults.ANIMATION_SPEED_MAX
        ) else com.yutheme.theme.ThemeDefaults.ANIMATION_SPEED
    }

    // ── 收藏 / 点赞 ────────────────────────────────────────────

    private fun idSet(ctx: Context, key: String): MutableSet<String> =
        (prefs(ctx).getStringSet(key, emptySet()) ?: emptySet()).toMutableSet()

    fun isFavorite(ctx: Context, id: String): Boolean = prefs(ctx).getStringSet(KEY_FAVS, emptySet())?.contains(id) == true

    fun setFavorite(ctx: Context, id: String, on: Boolean) {
        val s = idSet(ctx, KEY_FAVS)
        if (on) s.add(id) else s.remove(id)
        prefs(ctx).edit().putStringSet(KEY_FAVS, s).apply()
        AppLog.i("theme", if (on) "收藏 $id" else "取消收藏 $id")
    }

    fun isLiked(ctx: Context, id: String): Boolean = prefs(ctx).getStringSet(KEY_LIKES, emptySet())?.contains(id) == true

    fun setLiked(ctx: Context, id: String, on: Boolean) {
        val s = idSet(ctx, KEY_LIKES)
        if (on) s.add(id) else s.remove(id)
        prefs(ctx).edit().putStringSet(KEY_LIKES, s).apply()
        AppLog.i("theme", if (on) "点赞 $id" else "取消点赞 $id")
    }

    /** 订单记录：云端主题商城接入后填充；未接入时恒为空。 */
    fun orders(ctx: Context): List<String> = ThemeCloud.orders(ctx)

    // ── 目录 ──────────────────────────────────────────────────

    private fun themesDir(ctx: Context): File = File(ctx.filesDir, "themes").apply { mkdirs() }

    /** 免导入热加载目录：`/sdcard/Android/data/com.yutheme/files/themes/`。 */
    fun externalThemesDir(ctx: Context): File? = ctx.getExternalFilesDir("themes")

    private val builtinCache = arrayOfNulls<ThemePack>(1)

    private fun builtinPack(ctx: Context): ThemePack? {
        builtinCache[0]?.let { return it }
        val bytes = runCatching {
            ctx.assets.open("$ASSET_DIR/${AuroraBuiltin.FILE_NAME}").use { it.readBytes() }
        }.getOrNull() ?: AuroraBuiltin.zipBytes()
        val pack = ThemePack.parse(bytes)
        builtinCache[0] = pack
        return pack
    }

    private fun previewOf(pack: ThemePack): Bitmap? {
        val bytes = pack.previewBytes() ?: return null
        return runCatching {
            val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val max = 360
            if (b.width <= max && b.height <= max) b else {
                val s = max.toFloat() / maxOf(b.width, b.height)
                Bitmap.createScaledBitmap(b, (b.width * s).toInt().coerceAtLeast(1), (b.height * s).toInt().coerceAtLeast(1), true)
            }
        }.getOrNull()
    }

    private fun infoOf(ctx: Context, pack: ThemePack, builtin: Boolean): ThemeInfo {
        val theme = pack.toTheme()
        return ThemeInfo(
            id = pack.id,
            name = pack.name,
            version = pack.version,
            description = pack.description,
            author = pack.author,
            builtin = builtin,
            accent = theme.color("accent", ThemeDefaults.ACCENT),
            bubbleOut = theme.color("bubbleOut", ThemeDefaults.BUBBLE_OUT),
            background = theme.color("backdropFallback", ThemeDefaults.BACKDROP_FALLBACK),
            tags = pack.tags,
            favorite = isFavorite(ctx, pack.id),
            liked = isLiked(ctx, pack.id),
            updateAvailable = ThemeCloud.hasUpdate(pack.id, pack.version),
            preview = previewOf(pack)
        )
    }

    private val assetPackCache = LinkedHashMap<String, ThemePack?>()

    private fun assetThemeEntries(ctx: Context): List<Pair<String, ThemePack>> {
        val out = ArrayList<Pair<String, ThemePack>>()
        val names = runCatching { ctx.assets.list(ASSET_DIR)?.toList() ?: emptyList() }.getOrDefault(emptyList())
        for (n in names.sorted()) {
            if (!n.endsWith(ZIP_SUFFIX, ignoreCase = true)) continue
            val pack = assetPackCache.getOrPut(n) {
                runCatching { ctx.assets.open("$ASSET_DIR/$n").use { ThemePack.parse(it.readBytes()) } }.getOrNull()
            }
            if (pack != null) out.add(n to pack)
        }
        return out
    }

    private fun scanZipFiles(ctx: Context): List<File> {
        val out = ArrayList<File>()
        val dirs = listOfNotNull(themesDir(ctx), externalThemesDir(ctx))
        for (d in dirs) {
            val files = d.listFiles { f -> f.isFile && f.name.endsWith(ZIP_SUFFIX, ignoreCase = true) } ?: continue
        for (f in files) {
            if (f.length() > 0L) out.add(f)
        }
        }
        return out
    }

    fun list(ctx: Context): List<ThemeInfo> {
        val out = ArrayList<ThemeInfo>()
        val builtin = assetThemeEntries(ctx)
        if (builtin.isNotEmpty()) {
            for ((_, pack) in builtin) out.add(infoOf(ctx, pack, true))
        } else {
            builtinPack(ctx)?.let { out.add(infoOf(ctx, it, true)) }
        }
        val chosen = HashMap<String, Pair<File, ThemePack>>()
        for (f in scanZipFiles(ctx)) {
            val pack = runCatching { ThemePack.parse(f.readBytes()) }.getOrNull() ?: continue
            if (pack.id == BUILTIN_ID) continue
            val prev = chosen[pack.id]
            if (prev == null || f.lastModified() > prev.first.lastModified()) chosen[pack.id] = f to pack
        }
        for (info in chosen.values.map { infoOf(ctx, it.second, false) }.sortedBy { it.name.lowercase() }) {
            out.add(info)
        }
        // 微信热目录主题：由心跳告知（见 HotThemes）。id 已存在（内置/已导入同名包）时只打标记——
        // 选中后微信侧用热目录版本覆盖显示；不存在则追加一条，保证「列表里的每一项都选得中」。
        HotThemes.current(ctx)?.let { hot ->
            val idx = out.indexOfFirst { it.id == hot.id }
            if (idx >= 0) {
                out[idx] = out[idx].copy(hot = true)
            } else {
                out.add(ThemeInfo(
                    id = hot.id, name = hot.name, version = hot.version,
                    description = "来自微信热目录（即改即看）", author = "",
                    builtin = false, accent = ThemeDefaults.ACCENT, bubbleOut = ThemeDefaults.BUBBLE_OUT,
                    background = ThemeDefaults.BACKDROP_FALLBACK, hot = true
                ))
            }
        }
        return out
    }

    fun find(ctx: Context, id: String): ThemeInfo? = list(ctx).firstOrNull { it.id == id }

    fun readThemeBytes(ctx: Context, id: String?): ByteArray? {
        if (id.isNullOrBlank()) return null
        if (id == BUILTIN_ID) {
            val fromAssets = runCatching {
                ctx.assets.open("$ASSET_DIR/${AuroraBuiltin.FILE_NAME}").use { it.readBytes() }
            }.getOrNull()
            return fromAssets ?: AuroraBuiltin.zipBytes()
        }
        for ((name, pack) in assetThemeEntries(ctx)) {
            if (pack.id == id) {
                val bytes = runCatching { ctx.assets.open("$ASSET_DIR/$name").use { it.readBytes() } }.getOrNull()
                if (bytes != null) return bytes
            }
        }
        var best: File? = null
        for (f in scanZipFiles(ctx)) {
            val pack = runCatching { ThemePack.parse(f.readBytes()) }.getOrNull() ?: continue
            if (pack.id != id) continue
            if (best == null || f.lastModified() > best.lastModified()) best = f
        }
        if (best != null) {
            return try {
                best.readBytes()
            } catch (_: Throwable) {
                null
            }
        }
        return null
    }

    /**
     * 供微信整包查询应答用的 zip 字节：只有不超过 [BridgeProtocol.PUSH_ZIP_LIMIT] 的包才返回
     * （Binder 事务上限实测约 512KB）；更大的包返回 null，由微信侧直读 root 缓存 / 分片拉取兜底。
     */
    fun pushableZip(ctx: Context, id: String?): ByteArray? {
        val bytes = readThemeBytes(ctx, id) ?: return null
        return if (bytes.size <= BridgeProtocol.PUSH_ZIP_LIMIT) bytes else null
    }

    /** 按 offset/length 随机读取主题包 zip 分片（大主题分片广播兜底用，避免 Binder 事务上限）。 */
    fun readThemeChunk(ctx: Context, id: String?, offset: Long, length: Int): com.yutheme.bridge.ConfigSource.ThemeChunk {
        if (id.isNullOrBlank() || length <= 0) return com.yutheme.bridge.ConfigSource.ThemeChunk(-1L, null)
        val all = readThemeBytes(ctx, id) ?: return com.yutheme.bridge.ConfigSource.ThemeChunk(-1L, null)
        val total = all.size.toLong()
        if (offset >= total) return com.yutheme.bridge.ConfigSource.ThemeChunk(total, ByteArray(0))
        val n = minOf(length.toLong(), total - offset).toInt()
        return com.yutheme.bridge.ConfigSource.ThemeChunk(total, all.copyOfRange(offset.toInt(), offset.toInt() + n))
    }

    fun importFromUri(ctx: Context, uri: Uri): ImportResult {
        val bytes = try {
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        } catch (_: Throwable) {
            null
        }
        return importBytes(ctx, bytes)
    }

    fun importBytes(ctx: Context, raw: ByteArray?): ImportResult {
        if (raw == null || raw.isEmpty()) return ImportResult(false, "读取文件失败")
        var bytes = raw
        var pack = ThemePack.parse(bytes)
        if (pack == null) {
            // 兼容 wcx / cherrywechat 目录式主题包（manifest.json + colors.json + 场景图片）
            val converted = WcxThemeImporter.fromZip(raw)
            if (converted == null) return ImportResult(false, "不是有效的主题包（支持 .hctheme.zip 或 wcx 目录式主题 zip）")
            bytes = converted
            pack = ThemePack.parse(converted)
            if (pack == null) return ImportResult(false, "wcx 主题包转换失败")
        }
        if (pack.id == BUILTIN_ID) return ImportResult(false, "主题 id 不能使用内置保留 id：$BUILTIN_ID")
        if (!pack.id.matches(Regex("^[a-z0-9]+([._-][a-z0-9]+)*$"))) return ImportResult(false, "主题 id 非法：${pack.id}")
        // 主题包不再限 600KB：传输走微信外置缓存目录 + 分片广播兜底，均不受 Binder 限制
        return try {
            val target = File(themesDir(ctx), "${pack.id}.hctheme.zip")
            target.writeBytes(bytes)
            AppLog.i("theme", "导入主题：${pack.name} (${pack.id} v${pack.version}, ${bytes.size / 1024}KB)")
            ImportResult(true, "已导入：${pack.name}（${pack.id} v${pack.version}）", pack.id)
        } catch (t: Throwable) {
            AppLog.e("theme", "保存主题失败", t)
            ImportResult(false, "保存失败：${t.message}")
        }
    }

    fun delete(ctx: Context, id: String): Boolean {
        if (id == BUILTIN_ID) return false
        var ok = false
        val dirs = listOfNotNull(themesDir(ctx), externalThemesDir(ctx))
        for (d in dirs) {
            val files = d.listFiles { f -> f.isFile && f.name.endsWith(ZIP_SUFFIX, ignoreCase = true) } ?: continue
            for (f in files) {
                val pack = runCatching { ThemePack.parse(f.readBytes()) }.getOrNull()
                val match = (pack != null && pack.id == id) || f.name == "${sanitize(id)}$ZIP_SUFFIX"
                if (match && f.delete()) ok = true
            }
        }
        if (selectedId(ctx) == id) select(ctx, BUILTIN_ID)
        if (ok) AppLog.i("theme", "删除主题：$id")
        return ok
    }

    /**
     * 通知微信进程（已注册动态广播接收器）配置变了：立刻热切换 / 重读主题包 / 更新效果开关。
     * 另起后台线程用 root 把当前主题 zip 原子复制到微信外置缓存目录（微信进程直读，不受
     * Binder 广播大小限制），复制完成后**再广播一次**：避免微信收到第一次广播时 zip 还在复制中。
     */
    private fun notifyWeChat(ctx: Context) {
        sendConfigBroadcast(ctx)
        val appCtx = ctx.applicationContext ?: ctx
        val id = selectedId(ctx)
        if (!isEnabled(ctx) || id == BUILTIN_ID) return
        Thread {
            val copied = runCatching { syncThemeToWeChatCache(appCtx, id) }.getOrDefault(false)
            if (copied) {
                android.os.Handler(android.os.Looper.getMainLooper()).post { sendConfigBroadcast(appCtx) }
            }
        }.apply { isDaemon = true }.start()
    }

    private fun sendConfigBroadcast(ctx: Context) {
        try {
            val intent = Intent(BridgeProtocol.ACTION_CONFIG_CHANGED).apply {
                setPackage("com.tencent.mm")
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                putExtra(BridgeProtocol.EXTRA_ENABLED, isEnabled(ctx))
                putExtra(BridgeProtocol.EXTRA_THEME_ID, selectedId(ctx))
                putExtra(BridgeProtocol.EXTRA_EFFECTS, effects(ctx))
                putExtra(BridgeProtocol.EXTRA_ANIM_SPEED, effectiveAnimationSpeed(ctx))
                // 推 effective（已钳制）而非 prefs 原始值：老版本写入的越界覆盖值（如 wpOpacity=1.0
                // 全不透明蒙版会把微信内容完全盖住）必须在推送口压回安全区间
                putExtra(BridgeProtocol.EXTRA_WP_OPACITY, effectiveWallpaperOpacity(ctx))
            }
            ctx.sendBroadcast(intent)
        } catch (_: Throwable) {
        }
    }

    /** 执行一条 root 命令（3 秒超时，排空输出防阻塞，失败静默返回 false）。 */
    private fun runSu(cmd: String, timeoutSec: Long = 3): Boolean {
        val proc = try {
            ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
        } catch (_: Throwable) {
            return false
        }
        runCatching {
            val drain = Thread { runCatching { proc.inputStream.use { it.readBytes() } } }.apply { isDaemon = true }
            drain.start()
        }
        val finished = runCatching { proc.waitFor(timeoutSec, java.util.concurrent.TimeUnit.SECONDS) }.getOrDefault(false)
        if (!finished) {
            runCatching { proc.destroyForcibly() }
            return false
        }
        return runCatching { proc.exitValue() == 0 }.getOrDefault(false)
    }

    /**
     * 模块 App 用 root 把主题 zip 复制到微信自己的外置目录：
     * 微信进程可直接读自己的 external files dir，不受 Binder 广播大小限制（主题包不再限 600KB）。
     * 复制失败（无 root / 未授权）时不影响配置广播，由微信端回退到分片广播拉取。
     */
    private fun syncThemeToWeChatCache(ctx: Context, id: String): Boolean {
        if (id == BUILTIN_ID) return false
        val src = findThemeFile(ctx, id) ?: return false
        val dst = "${BridgeProtocol.WECHAT_CACHE_DIR}/${sanitize(id)}$ZIP_SUFFIX"
        val tmp = "$dst.tmp"
        // 先写同目录临时文件再 mv 原子替换：避免微信进程读到写了一半的 zip 导致解析失败
        val cmd = "mkdir -p '${BridgeProtocol.WECHAT_CACHE_DIR}' && cp -f '${src.absolutePath}' '$tmp' && chmod 666 '$tmp' && mv -f '$tmp' '$dst' && test -s '$dst'"
        return runSu(cmd)
    }

    /** 按主题 id 定位磁盘上的 zip 文件（导入目录优先最新；内置主题无文件返回 null）。 */
    private fun findThemeFile(ctx: Context, id: String): File? {
        var best: File? = null
        for (f in scanZipFiles(ctx)) {
            val pack = runCatching { ThemePack.parse(f.readBytes()) }.getOrNull() ?: continue
            if (pack.id == id && (best == null || f.lastModified() > best.lastModified())) best = f
        }
        return best
    }

    private fun sanitize(id: String): String = id.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(64)

    fun themeOf(ctx: Context, id: String): Theme? = readThemeBytes(ctx, id)?.let { ThemePack.parse(it)?.toTheme() }
}
