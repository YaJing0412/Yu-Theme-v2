package com.yutheme.bridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.yutheme.ui.ThemeStore

/**
 * 模块 App 进程里的广播应答器：回答微信进程 Hook 发来的配置/主题包查询。
 * 显式有序广播，无需申请任何权限。
 */
class ConfigReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            BridgeProtocol.ACTION_QUERY_CONFIG -> {
                // 微信进程发来查询 = Hook 注入存活（心跳）；快照供主页状态卡 / 模块自检展示
                runCatching {
                    com.yutheme.ui.DiagStore.update(context, intent.getStringExtra(BridgeProtocol.EXTRA_DIAG))
                }
                val bundle = Bundle().apply {
                    putBoolean(BridgeProtocol.EXTRA_ENABLED, ThemeStore.isEnabled(context))
                    putString(BridgeProtocol.EXTRA_THEME_ID, ThemeStore.selectedId(context))
                    putLong(BridgeProtocol.EXTRA_EFFECTS, ThemeStore.effects(context))
                    // 软件覆盖值必须随查询应答回传：微信侧 applyConfig 后会回查一次配置，
                    // 若这里缺字段，回查结果(0)会覆盖刚推送的覆盖值 → 滑杆调了不生效
                    putFloat(BridgeProtocol.EXTRA_ANIM_SPEED, ThemeStore.animationSpeedOverride(context))
                    putFloat(BridgeProtocol.EXTRA_WP_OPACITY, ThemeStore.wallpaperOpacityOverride(context))
                }
                setResultExtras(bundle)
            }
            BridgeProtocol.ACTION_QUERY_THEME -> {
                val id = intent.getStringExtra(BridgeProtocol.EXTRA_THEME_ID)
                val bytes = ThemeStore.readThemeBytes(context, id)
                val bundle = Bundle()
                if (bytes != null && bytes.isNotEmpty()) bundle.putByteArray(BridgeProtocol.EXTRA_ZIP, bytes)
                setResultExtras(bundle)
            }
        }
    }
}
