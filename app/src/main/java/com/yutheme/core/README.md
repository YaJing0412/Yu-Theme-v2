# core — 引擎与功能模块（仅微信进程）

依赖 `contract`、`theme`、`bridge`。入口 `ThemeEngine.start(app, classLoader)`，由 `ThemeEntry` 调用。

| 分组 | 文件 |
|---|---|
| 调度 | `ThemeEngine.kt`（配置应用、Activity 生命周期、挂层禁令）、`HotThemeWatcher.kt`（热目录轮询） |
| 守护与还原 | `PageScope.kt`（页面范围与豁免）、`GuardRegistry.kt`（哨兵守护）、`ViewStateBackup.kt`（改动备份/还原）、`Tags.kt` |
| 诊断 | `DiagnosticsState.kt`（随心跳回传 App） |
| 外观 | `PageBackdropModule`、`HomePagesModule`、`ListSurfaceHelper`、`Drawables`、`TextStyler`、`NeumorphicPainter`、`MonetColors` |
| 聊天与底栏 | `ChatPageModule`、`ChatBubbleModule`、`AppPanelModule`、`EmojiPanelModule`、`PopupMenuModule`、`FloatingBottomBarModule`、`TabLiquidEffect`、`PageIconsModule` |
| 微信行为功能 | `EffectsModule.kt`（不依赖主题，`enabled=false` 也生效） |

## 模块约定
- `install(classLoader)`：启动时装一次 hook。
- `apply(activity, session)` / `applyToHost(activity, decor, host, session)`：每次刷新调用，必须幂等。
- 只读 `ThemeSession`，不解析 theme.json，不读配置，不写死外观。
- 改了 View 就要能还原：登记到 `ViewStateBackup` 或在 `apply` 的关闭分支还原。

## 已知坑
- `dpClamped` 用 `theme.dp()` 钳制，避免二次乘 density。
- 豁免页（`isSecureActivity` / `isFlutterHost`）在前台时 `overlaySuspended=true`，任何路径不得挂壁纸层。
