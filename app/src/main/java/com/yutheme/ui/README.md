# ui — 模块 App 界面（仅 App 进程）

依赖 `contract`、`theme`。不依赖 `core`（微信进程代码），不直接依赖 `bridge`（由 `com.yutheme.App` 注入）。

| 文件 | 内容 |
|---|---|
| `MainActivity.kt` | 主题列表 / 详情 / 设置页 |
| `ThemeStore.kt` | 配置存取、主题列表、导入导出、通知微信 |
| `HotThemes.kt` | 微信热目录主题登记（来自心跳） |
| `DiagStore.kt` | 微信进程诊断快照 |
| `AppLog.kt` | App 日志 |
| `WcxThemeImporter.kt` | 旧格式主题包导入 |
| `ThemeCloud.kt` | 云端主题接口（预留，默认空实现） |

## 输入 / 输出
- 输出：通过 `ThemeStore.select / setEnabled / setEffect / setXxx` 写配置并通知微信（`ACTION_CONFIG_CHANGED`）。
- 输入：`App` 收到微信查询时经 `ConfigSource` 读取 `ThemeStore`。

## 不变量
- 默认不应用主题；点「使用此主题」才启用。
- 设置页开关分两组：依赖主题的效果 / 不依赖主题的微信功能，文案必须与实际一致。
