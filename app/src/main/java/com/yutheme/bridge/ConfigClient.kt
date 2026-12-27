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
import com.yutheme.core.EffectFlags

/**
 * 微信进程内（Hook 侧）的配置读取客户端。
 *
 * 模块 App 的体积很小，单独进程；主题选择/导入存在模块自己的 SharedPreferences。
 * 这里用「显式有序广播」拿配置和导入主题 zip —— 微信没有 QUERY_ALL_PACKAGES，
 * ContentProvider 会被 Android 11+ 包可见性拦掉，显式广播不受影响。
 * 广播拿不到时回落到内置 Aurora（保证模块始终可用）；effects 为效果开关位掩码。
 */
object ConfigClient {
    private const val TAG = "YuTheme"

    data class Config(
        val enabled: Boolean,
        val themeId: String,
        val effects: Long = EffectFlags.ALL,
        /** 软件覆盖的动效速度倍率（<=0 = 未覆盖、跟随主题 token）。 */
        val animationSpeed: Float = 0f,
        /** 软件覆盖的壁纸悬浮层不透明度（<=0 = 未覆盖、跟随主题 token）。 */
        val wallpaperOpacity: Float = 0f
    )

    interface Listener {
        fun onConfig(config: Config, forceReload: Boolean = false)
        fun onThemeZip(themeId: String, bytes: ByteArray?)
    }

    @Volatile
    var current: Config = Config(true, BridgeProtocol.BUILTIN_THEME_ID, EffectFlags.ALL)
        private set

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
                    putExtra(BridgeProtocol.EXTRA_DIAG, com.yutheme.core.DiagnosticsState.snapshotJson(context))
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

    /** 向模块 App 要导入主题包的 zip 字节（内置主题在 Hook 代码里自带，不走这里）。 */
    fun requestThemeZip(context: Context, themeId: String) {
        try {
            val intent = Intent(BridgeProtocol.ACTION_QUERY_THEME).apply {
                setClassName(BridgeProtocol.MODULE_PACKAGE, BridgeProtocol.RECEIVER_CLASS)
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                putExtra(BridgeProtocol.EXTRA_THEME_ID, themeId)
            }
            val resultReceiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context?, i: Intent?) {
                    val bytes: ByteArray? = try {
                        getResultExtras(false)?.getByteArray(BridgeProtocol.EXTRA_ZIP)
                    } catch (t: Throwable) {
                        null
                    }
                    Log.i(TAG, "theme zip queried: id=$themeId bytes=${bytes?.size ?: 0}")
                    listener?.onThemeZip(themeId, bytes)
                }
            }
            context.sendOrderedBroadcast(intent, null, resultReceiver, mainHandler, Activity.RESULT_OK, null, null)
        } catch (t: Throwable) {
            Log.w(TAG, "query theme failed: ${t.message}")
            listener?.onThemeZip(themeId, null)
        }
    }
}
