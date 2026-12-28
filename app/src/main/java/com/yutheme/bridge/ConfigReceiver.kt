package com.yutheme.bridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.yutheme.contract.BridgeProtocol

/**
 * 模块 App 进程里的广播应答器（桥的 App 侧那一端）：回答微信进程 Hook 发来的配置 / 主题包查询。
 * 显式有序广播，无需申请任何权限。
 *
 * 本类只做「协议字段 ↔ [ConfigSource]」的翻译，不认识任何存储实现；
 * 数据由 [ConfigServer.source] 提供（App 启动时注入，见 [com.yutheme.App]）。
 */
class ConfigReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val source = ConfigServer.source ?: return
        when (intent.action) {
            BridgeProtocol.ACTION_QUERY_CONFIG -> {
                source.onHeartbeat(context, intent.getStringExtra(BridgeProtocol.EXTRA_DIAG))
                val cfg = runCatching { source.snapshot(context) }.getOrNull() ?: return
                // 软件覆盖值（animationSpeed / wallpaperOpacity）必须随查询应答回传：
                // 微信侧 applyConfig 后会回查一次配置，若这里缺字段，回查结果(0)会覆盖刚推送的覆盖值 → 滑杆调了不生效
                setResultExtras(Bundle().apply {
                    putBoolean(BridgeProtocol.EXTRA_ENABLED, cfg.enabled)
                    putString(BridgeProtocol.EXTRA_THEME_ID, cfg.themeId)
                    putLong(BridgeProtocol.EXTRA_EFFECTS, cfg.effects)
                    putFloat(BridgeProtocol.EXTRA_ANIM_SPEED, cfg.animationSpeed)
                    putFloat(BridgeProtocol.EXTRA_WP_OPACITY, cfg.wallpaperOpacity)
                })
            }
            BridgeProtocol.ACTION_QUERY_THEME -> {
                val id = intent.getStringExtra(BridgeProtocol.EXTRA_THEME_ID)
                val offset = intent.getLongExtra(BridgeProtocol.EXTRA_OFFSET, -1L)
                setResultExtras(Bundle().apply {
                    if (offset >= 0L) {
                        // 分片拉取：大主题包超出 Binder 事务上限时的兜底通道，每次最多返回 length 字节
                        val length = intent.getIntExtra(BridgeProtocol.EXTRA_LENGTH, 0)
                        val chunk = runCatching { source.themeChunk(context, id, offset, length) }.getOrNull()
                        if (chunk != null) {
                            putLong(BridgeProtocol.EXTRA_TOTAL, chunk.total)
                            if (chunk.bytes != null && chunk.bytes.isNotEmpty()) {
                                putByteArray(BridgeProtocol.EXTRA_ZIP, chunk.bytes)
                            }
                        }
                    } else {
                        // 整包应答（兼容旧客户端）：实现方须保证字节量不超过 Binder 安全上限
                        val bytes = runCatching { source.themeBytes(context, id) }.getOrNull()
                        if (bytes != null && bytes.isNotEmpty()) putByteArray(BridgeProtocol.EXTRA_ZIP, bytes)
                    }
                })
            }
        }
    }
}
