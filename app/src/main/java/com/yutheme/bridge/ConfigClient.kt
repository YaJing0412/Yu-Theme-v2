package com.yutheme.bridge

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.yutheme.contract.EffectFlags
import com.yutheme.contract.BridgeProtocol
import com.yutheme.contract.Config

/**
 * 微信进程内（Hook 侧）的配置读取客户端。
 *
 * 模块 App 的体积很小，单独进程；主题选择/导入存在模块自己的 SharedPreferences。
 * 这里用「显式有序广播」拿配置和导入主题 zip —— 微信没有 QUERY_ALL_PACKAGES，
 * ContentProvider 会被 Android 11+ 包可见性拦掉，显式广播不受影响。
 * 广播拿不到时回落到内置 Aurora（保证模块始终可用）；effects 为效果开关位掩码。
 *
 * 输出类型统一为 [Config]（契约层）；推送(pushed)与回查(queried)两条路径都在这里做越界钳制，
 * 保证引擎拿到的 Config 永远是合法值。
 */
object ConfigClient {
    private const val TAG = "YuTheme"
    private const val CHUNK_BYTES = 384 * 1024
    private const val MAX_CHUNKS = 4096

    interface Listener {
        fun onConfig(config: Config, forceReload: Boolean = false)
        fun onThemeZip(themeId: String, bytes: ByteArray?)
    }

    @Volatile
    var current: Config = Config(true, BridgeProtocol.BUILTIN_THEME_ID, EffectFlags.ALL)
        private set

    /** 诊断快照提供者（由 core 层启动时登记）；桥不认识诊断实现，只负责随查询捎带。 */
    @Volatile
    var diagProvider: ((Context) -> String?)? = null

    private var appRef: Application? = null
    private var listener: Listener? = null
    private var started = false
    private val mainHandler = Handler(Looper.getMainLooper())

    private val changeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            val enabled = intent.getBooleanExtra(BridgeProtocol.EXTRA_ENABLED, true)
            val themeId = intent.getStringExtra(BridgeProtocol.EXTRA_THEME_ID)
                ?.takeIf { it.isNotBlank() } ?: BridgeProtocol.BUILTIN_THEME_ID
            val effects = intent.getLongExtra(BridgeProtocol.EXTRA_EFFECTS, EffectFlags.ALL)
            val animSpeed = intent.getFloatExtra(BridgeProtocol.EXTRA_ANIM_SPEED, 0f)
            val wpOpacity = intent.getFloatExtra(BridgeProtocol.EXTRA_WP_OPACITY, 0f)
            // 防御：旧版模块 App 推送的越界覆盖值（wpOpacity=1.0 会全盖微信内容）在这里强制压回
            val cfg = Config(
                enabled, themeId, effects,
                if (animSpeed > 0f) animSpeed.coerceIn(0.25f, 4f) else 0f,
                if (wpOpacity > 0f) wpOpacity.coerceIn(0.05f, 0.70f) else 0f
            )
            Log.i(TAG, "config pushed: enabled=${cfg.enabled} theme=${cfg.themeId} animSpeed=${cfg.animationSpeed} wpOpacity=${cfg.wallpaperOpacity}")
            // 显式推送（包括覆盖导入同 ID 主题包）始终触发重载，防止 packCache 命中旧数据
            current = cfg
            listener?.onConfig(cfg, forceReload = true)
        }
    }

    fun start(app: Application, listener: Listener) {
        if (started) return
        started = true
        appRef = app
        this.listener = listener
        try {
            val filter = IntentFilter(BridgeProtocol.ACTION_CONFIG_CHANGED)
            app.registerReceiver(changeReceiver, filter, Context.RECEIVER_EXPORTED)
        } catch (t: Throwable) {
            Log.w(TAG, "registerReceiver failed: ${t.message}")
        }
        refreshConfig(app)
    }

    /** 主动向模块 App 查一次配置（异步，结果到达后回调 listener）。 */
    fun refreshConfig(context: Context) {
        try {
            val intent = Intent(BridgeProtocol.ACTION_QUERY_CONFIG).apply {
                setClassName(BridgeProtocol.MODULE_PACKAGE, BridgeProtocol.RECEIVER_CLASS)
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                // 携带诊断快照：模块 App 收到这次查询本身即证明 Hook 注入存活（心跳 + 状态）
                runCatching {
                    putExtra(BridgeProtocol.EXTRA_DIAG, diagProvider?.invoke(context))
                }
            }
            val resultReceiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context?, i: Intent?) {
                    try {
                        val extras = getResultExtras(true) ?: return
                        val enabled = extras.getBoolean(BridgeProtocol.EXTRA_ENABLED, true)
                        val themeId = extras.getString(BridgeProtocol.EXTRA_THEME_ID)
                            ?.takeIf { it.isNotBlank() } ?: BridgeProtocol.BUILTIN_THEME_ID
                        val effects = extras.getLong(BridgeProtocol.EXTRA_EFFECTS, EffectFlags.ALL)
                        val animSpeed = extras.getFloat(BridgeProtocol.EXTRA_ANIM_SPEED, 0f)
                        val wpOpacity = extras.getFloat(BridgeProtocol.EXTRA_WP_OPACITY, 0f)
                        val cfgRaw = Config(enabled, themeId, effects, animSpeed, wpOpacity)
                        val cfg = cfgRaw.copy(
                            animationSpeed = if (cfgRaw.animationSpeed > 0f) cfgRaw.animationSpeed.coerceIn(0.25f, 4f) else 0f,
                            wallpaperOpacity = if (cfgRaw.wallpaperOpacity > 0f) cfgRaw.wallpaperOpacity.coerceIn(0.05f, 0.70f) else 0f
                        )
                        if (cfg != current) {
                            Log.i(TAG, "config queried: enabled=${cfg.enabled} theme=${cfg.themeId} animSpeed=${cfg.animationSpeed} wpOpacity=${cfg.wallpaperOpacity}")
                            current = cfg
                            listener?.onConfig(cfg)
                        }
                    } catch (t: Throwable) {
                        Log.w(TAG, "config result parse failed: ${t.message}")
                    }
                }
            }
            context.sendOrderedBroadcast(intent, null, resultReceiver, mainHandler, Activity.RESULT_OK, null, null)
        } catch (t: Throwable) {
            Log.w(TAG, "query config failed: ${t.message}")
        }
    }

    /**
     * 取导入主题包的 zip 字节（内置主题在 Hook 代码里自带，不走这里）。
     *
     * 传输策略（主题包不限大小，移植自 V1）：
     *  1. 模块 App 拥有 root，导入/选择主题时已用 su 把 zip 原子复制到微信自己的外置目录
     *     `Android/data/com.tencent.mm/files/YuThemeCache/<id>.hctheme.zip`；
     *     微信进程直接读自己的 external files dir，不受 Binder 大小限制。
     *  2. 缓存不存在（App 侧无 root / 尚未同步完成）时回退分片广播：每次 384KB，
     *     循环拉取直到收齐，同样不受 600KB / 1MB Binder 限制。
     */
    fun requestThemeZip(context: Context, themeId: String) {
        val appCtx = context.applicationContext ?: context
        Thread {
            // 1. 微信外置目录里由模块 App 原子写入的缓存（tmp+mv，不会读到半包）
            val cached = readWeChatCache(themeId)
            if (cached != null && cached.isNotEmpty()) {
                Log.i(TAG, "theme zip from wechat cache: id=$themeId bytes=${cached.size}")
                mainHandler.post { listener?.onThemeZip(themeId, cached) }
                return@Thread
            }
            // 2. 兜底：分片广播拉取
            Log.i(TAG, "theme zip not cached, chunked fetch: id=$themeId")
            mainHandler.post { requestThemeZipChunked(appCtx, themeId) }
        }.apply { isDaemon = true }.start()
    }

    private fun safeId(themeId: String): String = themeId.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(64)

    /** 读模块 App 用 root 同步到微信外置目录的主题 zip；直接拼路径，不走 getExternalFilesDir（部分 ROM 首调慢 1s+）。 */
    private fun readWeChatCache(themeId: String): ByteArray? {
        return try {
            val f = java.io.File(BridgeProtocol.WECHAT_CACHE_DIR, "${safeId(themeId)}.hctheme.zip")
            if (!f.isFile || f.length() <= 0L) null else f.readBytes()
        } catch (_: Throwable) {
            null
        }
    }

    /** 分片广播兜底：offset 顺序拉取，每片 ≤ [CHUNK_BYTES]，拼齐后回调。 */
    private fun requestThemeZipChunked(context: Context, themeId: String) {
        val out = java.io.ByteArrayOutputStream()
        var total = -1L
        var guard = 0
        fun requestChunk(offset: Long) {
            if (++guard > MAX_CHUNKS) {
                Log.w(TAG, "theme zip chunked aborted: too many chunks id=$themeId")
                listener?.onThemeZip(themeId, null)
                return
            }
            try {
                val intent = Intent(BridgeProtocol.ACTION_QUERY_THEME).apply {
                    setClassName(BridgeProtocol.MODULE_PACKAGE, BridgeProtocol.RECEIVER_CLASS)
                    addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                    putExtra(BridgeProtocol.EXTRA_THEME_ID, themeId)
                    putExtra(BridgeProtocol.EXTRA_OFFSET, offset)
                    putExtra(BridgeProtocol.EXTRA_LENGTH, CHUNK_BYTES)
                }
                val resultReceiver = object : BroadcastReceiver() {
                    override fun onReceive(c: Context?, i: Intent?) {
                        val extras = try {
                            getResultExtras(false)
                        } catch (_: Throwable) {
                            null
                        }
                        val chunk = extras?.getByteArray(BridgeProtocol.EXTRA_ZIP)
                        val reportedTotal = extras?.getLong(BridgeProtocol.EXTRA_TOTAL, -1L) ?: -1L
                        if (chunk == null || chunk.isEmpty()) {
                            // 空分片 = 到尾/出错：已收到数据且拼满（或 total 未知）则交付，否则判失败
                            val res = if (out.size() > 0 && (total < 0 || out.size().toLong() == total)) out.toByteArray() else null
                            Log.i(TAG, "theme zip chunked done: id=$themeId total=${res?.size ?: 0} reported=$reportedTotal")
                            listener?.onThemeZip(themeId, res)
                            return
                        }
                        if (reportedTotal > 0) total = reportedTotal
                        out.write(chunk)
                        if (total > 0 && out.size() < total) {
                            requestChunk(out.size().toLong())
                        } else {
                            val bytes = out.toByteArray()
                            Log.i(TAG, "theme zip chunked done: id=$themeId bytes=${bytes.size} chunks=$guard")
                            listener?.onThemeZip(themeId, bytes)
                        }
                    }
                }
                context.sendOrderedBroadcast(intent, null, resultReceiver, mainHandler, Activity.RESULT_OK, null, null)
            } catch (t: Throwable) {
                Log.w(TAG, "query theme chunk failed: ${t.message}")
                listener?.onThemeZip(themeId, null)
            }
        }
        requestChunk(0L)
    }
}
