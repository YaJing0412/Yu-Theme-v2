# Yu-Theme v2（com.yutheme）

微信界面主题引擎 LSPosed 模块。**v2 重构为「主题引擎 + 主题包」架构**：APK 只内置默认主题 **Aurora 极光**，其余主题以主题包导入（`*.hctheme.zip` / wcx 目录式主题 zip），后期接入云端下发。

- 包名 / applicationId：`com.yutheme`；入口：`com.yutheme.ThemeEntry`
- 旧模块 `h.Hchat` / Weave 请停用，LSPosed 只勾选本模块 + 微信
- 界面：原生 View 自绘 · 小清新玻璃风 · 4 Tab（主页 / 主题 / 日志 / 设置）
- 版本：2.0.0（v1 仓库 `YaJing0412/Yu-Theme` 保留不动）

## 特性

- **主题包驱动**：主题包 = `.hctheme.zip`（`theme.json` + `assets/`）；模块 App 导入 / 免导入目录 / 微信热加载目录三路生效
- **wcx 兼容导入**：`manifest.json + colors.json + 场景图` 的 wcx / cherrywechat 目录式主题 zip 可一键转换为 `.hctheme.zip`
- **15+ 项效果开关**（设置页逐项控制，实时下发微信进程）：
  - 基础外观：壁纸 / 玻璃卡片 / 图标换肤（底栏·列表·面板·菜单）
  - 页面与面板：悬浮胶囊底栏 / 聊天页（气泡·顶栏·输入栏）/ 加号面板 / 表情面板（含删除键）/ 四 Tab 独立背景
  - 附加美化：会话未读突出 / 我页精简 / 隐藏其他设备横幅 / 莫奈取色（系统壁纸主色）/ 对话框窗口级模糊 / 资料卡居中 / 隐藏主页下滑「最近」页
- **防回弹与可还原**：哨兵 `GuardRegistry` 守护关键控件；关闭总开关或任一效果位时，按 `ViewStateBackup` 还原微信原生界面
- **主题页**：本地 / 收藏 / 点赞 / 订单记录 分段，3 列预览卡（正在使用 / 有更新角标），卡片操作 使用 / 收藏 / 点赞 / 删除
- **云端预留**：`ThemeCloudSource` 接口（列表 / 拉取 / 订单 / 预览），默认未接入、不发任何网络请求
- **构建双通道**：`main` 推送自动构建并发布预发布 `v2-preview`；`dev` 分支发布 `dev-test`

## 主题包与目录

```
主题包 zip 根目录：
  theme.json                       # format=HchatTheme, schemaVersion=1, tokens / assets
  assets/backgrounds/chat_bg.jpg   # 壁纸
  assets/bubbles/in.png out.png    # 可选：九宫格气泡
  assets/icons/...                 # 可选：tab_* / panel_* / page_* / menu_* 图标
  assets/tabBackgrounds/...        # 可选：四个 Tab 独立背景
  assets/preview.png               # 可选：主题页预览图（缺省用壁纸）
```

| 用途 | 路径 / 做法 |
|---|---|
| 模块 App 导入 | 主题页或主页「从 SD 卡导入主题包」（SAF，≤600KB） |
| 模块免导入目录 | `/sdcard/Android/data/com.yutheme/files/themes/*.hctheme.zip` |
| 微信热加载（优先级最高） | `/sdcard/Android/data/com.tencent.mm/files/YuTheme/` |
| 内置主题 | `app/src/main/assets/themes/aurora.hctheme.zip`（`AuroraBuiltin` 字节兜底） |
| 热加载日志 | `adb logcat -s YuTheme:I` |

## 代码地图

| 路径 | 作用 |
|---|---|
| `core/ThemeEngine.kt` | 配置监听、主题加载、会话快照、生命周期调度、热主题优先、效果位门控 |
| `core/EffectFlags.kt` | 效果开关位掩码（16 位），跨进程随广播下发 |
| `core/EffectsModule.kt` | 附加美化：设备横幅 / 最近页 / 对话框模糊 / 我页精简 / 资料卡居中 / 四 Tab 背景 / 未读突出 |
| `core/MonetColors.kt` | 莫奈取色（系统壁纸主色 → accent / 发送气泡） |
| `core/GuardRegistry.kt` | 哨兵登记表 + PreDraw 快/慢路径（支持注销） |
| `core/ViewStateBackup.kt` | 脏标记备份与还原 |
| `core/PageBackdropModule.kt`、`HomePagesModule.kt`、`FloatingBottomBarModule.kt`、`ChatPageModule.kt`、`ChatBubbleModule.kt`、`AppPanelModule.kt`、`EmojiPanelModule.kt`、`PopupMenuModule.kt`、`PageIconsModule.kt`、`TextStyler.kt` | 分组件接管模块（沿用 v1，受效果开关门控） |
| `theme/ThemePack.kt`、`ThemeSession.kt`、`AuroraBuiltin.kt` | 主题包解析 / 会话快照 / Aurora 内置兜底 |
| `bridge/` | 模块 App ↔ 微信进程显式有序广播桥（含 effects 位） |
| `ui/MainActivity.kt` | 玻璃风 4 Tab 管理界面（原生 View 自绘） |
| `ui/ThemeStore.kt` | 主题仓库（内置 + 内部/外部目录 + 导入/删除 + 收藏/点赞 + 效果开关 + 通知微信） |
| `ui/ThemeCloud.kt` | 云端主题源接口（预留） |
| `ui/WcxThemeImporter.kt` | wcx 目录式主题 → `.hctheme.zip` 转换 |
| `ui/AppLog.kt` | 环形运行日志（240 条） |
| `design/aurora/` | Aurora 主题源文件与生成脚本 |
| `docs/` | `01` 架构 / `02` 主题制作指南 / `03` v2 重构说明 |

## 构建

- 本地：JDK 21 + Gradle 9.7.1 + Android SDK 37，`sh ./gradlew :app:assembleDebug`（版本号由 `YUTHEME_VERSION_NAME` / `YUTHEME_VERSION_CODE` 注入）
- 调试签名：`signing/debug.p12`（覆盖安装不换签名）
- 重新生成 Aurora 主题包：`python design/aurora/build_aurora.py`（需 Pillow）

## 许可

**GPL-3.0**。界面美化功能思路与部分实现参考 [Johnny520/wcx](https://github.com/Johnny520/wcx)，依 GPL-3.0 要求本项目整体以 GPL-3.0 发布，完整条款见 `LICENSE`。
