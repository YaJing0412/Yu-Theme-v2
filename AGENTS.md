# Yu-Theme v2 — Agent 协作指南

给同时在本仓库工作的多个 AI 看的入口文档。动手前先读完本页，再看自己板块的 `README.md`。

## 1. 构建

```bash
# 本地构建（唯一出包方式，约 30~60 秒）：bash build_v2.sh <tag>
# 产物：Hchat-主题包-交接/apk/Yu-Theme-v2-<tag>-local-debug.apk
# 构建前自动跑两道闸门：scripts/check_layers.py（分层依赖）、scripts/sync_builtin.py（内置包双份一致）
```

- JDK 21 / Gradle / Android SDK 都在 `_buildtools/`，脚本已写死路径，不要另装。
- 本机没有其它 JDK，不要改用云端 CI 出包。
- 涉及 Aurora 内置包的改动：只改 `app/src/main/assets/themes/aurora.hctheme.zip`，然后跑
  `python scripts/sync_builtin.py --write`。微信进程加载的是 `AuroraBuiltin.kt` 里的字节，不是 zip。

## 2. 分层（只能向下依赖）

```
ui      模块 App 界面（仅 App 进程）
core    主题引擎 + 功能模块（仅微信进程）
bridge  进程间桥：ConfigClient（微信侧）/ ConfigReceiver + ConfigSource（App 侧）
theme   主题包解析 → Theme(token 访问器) → ThemeSession(像素化快照)
contract 契约：BridgeProtocol / Config / EffectFlags（任何层都可依赖）
```

规则由 `scripts/check_layers.py` 强制；改动规则必须同步 `docs/04-架构与接口.md`。
`com.yutheme.App`（Application）与 `ThemeEntry`（Xposed 入口）是组装根，负责把各层接起来。

## 3. 板块划分

| 板块 | 目录 | 职责 | 对外接口（不许改签名） |
|---|---|---|---|
| 协议与桥 | `contract/` `bridge/` | 广播常量、配置结构、两进程收发 | `Config`、`EffectFlags`、`BridgeProtocol`、`ConfigClient`、`ConfigSource` |
| 主题数据 | `theme/` | zip 解析、token 读取、像素化快照、内置包 | `ThemePack.parse`、`Theme`、`ThemeSession` |
| 引擎调度 | `core/ThemeEngine.kt` `HotThemeWatcher` `PageScope` `GuardRegistry` `ViewStateBackup` `DiagnosticsState` `Tags` | 生命周期、配置应用、守护、热目录 | `ThemeEngine.start/isActive/featuresEnabled/scheduleRefresh` |
| 外观模块 | `core/PageBackdropModule` `HomePagesModule` `ListSurfaceHelper` `Drawables` `TextStyler` `NeumorphicPainter` `MonetColors` | 壁纸、卡片、文字、拟物光影 | `install(classLoader)` + `apply(activity, session)` / `applyToHost(activity, decor, host, session)` |
| 聊天与底栏模块 | `core/ChatPageModule` `ChatBubbleModule` `AppPanelModule` `EmojiPanelModule` `PopupMenuModule` `FloatingBottomBarModule` `TabLiquidEffect` `PageIconsModule` `EffectsModule` | 聊天页、气泡、面板、底栏、图标、微信行为功能 | 同上；行为类功能另走 `EffectsModule.applyBehaviorOnly(activity)` |
| App 界面 | `ui/` | 主题列表/详情/设置、配置存储、诊断展示 | `ThemeStore.*`、`DiagStore`、`HotThemes` |
| 主题包设计 | `design/` `app/src/main/assets/themes/` `docs/02-主题制作指南.md` | 主题包内容（不改 Kotlin） | `theme.json` 格式 |

每个目录下有一份 `README.md`，写明该层的输入、输出、不变量和常见坑。

## 4. 改代码时的硬规则

1. **只改本板块目录内的文件。** 需要别的板块配合时，停下来写清楚「需要谁、加什么接口、为什么」，不要自己跨板块改。
2. **对外接口不变，只改内部。** 接口 = 上表最后一列。确需改接口：先改 `docs/04-架构与接口.md`，再通知所有依赖方。
3. **新增配置字段**走 `contract.Config` + `BridgeProtocol.EXTRA_*`，只能加字段（带默认值），不能改名、改类型。
4. **新增效果开关**：在 `EffectFlags` 追加下一个 bit 并更新 `ALL`，在 `ui/MainActivity.effectGroups` 登记文案，在消费它的模块里判断。
5. **模块只读 `ThemeSession`**，不在模块里解析 `theme.json`，不在模块里读配置。
6. **还原要成对**：任何改了 View 的地方，都要能在 `ViewStateBackup` / `restore` 路径还原，否则关主题会留残留。
7. 不写死任何主题外观（颜色、尺寸、图标）。外观全部来自 token，缺省值放 `ThemeDefaults`。

任务下发模板：

```
定期维护：梳理当前项目依赖关系，做分层解耦，固定模块间输入输出接口，接口不变只改内部。
改代码时：本次只修改【XX 层】内部代码，其他模块和对外接口全部保持原样。
```

## 5. 主题选择与切换（语义）

- **App 里选中的主题 id 是唯一真相。** 微信侧只应用 `config.themeId` 对应的主题。
- 默认不应用主题（`enabled=false`）；在主题页点「使用此主题」才启用。
- 微信热目录 `/sdcard/Android/data/com.tencent.mm/files/YuTheme/` 是微信私有目录，App 读不到。
  微信进程通过心跳把热目录主题 id 告诉 App，它出现在主题列表里（带「热目录」标记）。
  **选中它之后**，推到热目录的每次修改都会即时生效；没选中就不会覆盖当前主题。
- 覆盖值钳制：`animationSpeed` 0.25~4，`wallpaperOpacity` 0.05~0.70（1.0 会完全盖住微信内容）。
- 微信行为类功能（隐藏横幅、隐藏最近页、对话框模糊等）不依赖主题，`enabled=false` 时也生效。

## 6. 验证

- 构建通过 + `check_layers.py` 通过只是底线，功能改动必须真机验证。
- 真机：无线 adb，端口每次会变（`adb connect <ip>:<port>`）；设备序列号要用 `-s` 显式指定。
- 日志：`adb logcat -d | grep YuTheme`，关键行 `session applied: theme=<id>`、`page icon themed`、`config pushed`。
- 截图会骗人：Flutter 页面（微信设置页）截出来是空白，要以日志为准。
- Git Bash 里 adb 的远程路径前加 `MSYS_NO_PATHCONV=1`，否则 `/storage/...` 会被改写成 Windows 路径。

## 7. 踩过的坑（别再踩）

| 现象 | 根因 | 规则 |
|---|---|---|
| 改了 Aurora 包，微信里没变 | 微信加载的是 `AuroraBuiltin.kt` 的字节 | 改 zip 后跑 `sync_builtin.py --write` |
| 底栏/弹窗整体变大 | `dpClamped` 把已乘 density 的值又乘了一次 | 钳制用 `theme.dp()`（裸 dp），最后只乘一次 density |
| 切页动画变蓝 | 莫奈取色覆盖了主题声明的颜色 | 优先级：自定义覆盖 > 主题 accent > 莫奈兜底 |
| 设置页文字看不清 | 微信主页的延迟任务把壁纸蒙版重新挂回 | ~~豁免页在前台期间 `overlaySuspended` 禁止任何挂层~~ 已废弃（见下） |
| 服务/收藏/设置/朋友圈整页空白 | v2.8~v2.14 的「decorView 顶层壁纸悬浮蒙版」把 SurfaceView 内容盖死（SurfaceView Z 序在窗口所有 View 之下）；passive 豁免名单又造成豁免页完全无主题 | **蒙版机制已整体删除（v1logic）**：壁纸只铺「根容器 background + window 兜底色」（V1 逻辑），全程不向 decorView 插任何 View，`isPassiveSurface`/`overlaySuspended`/`applyWallpaperOverlay` 一律不得复活 |
| 下拉小程序面板图标被换（搜索放大镜→双环、小程序→四宫格） | PageIconsModule 用 `pageKeyForLabel`（contains 匹配）+ findRowIcon 只判 `cx < label.x` 且向上 8 层：小程序面板里「出行服务」「我的小程序」被 contains 命中，向上越级抓到别的图标 | 改用 `pageKeyForLabelStrict`（仅 equals）+ findRowIcon 行内几何约束（|cy差|≤12dp 且与标签紧邻左侧 gap -8..96dp，最多 5 层）。新增页面图标匹配必须同时满足这两条 |
| 通讯录「我的企业及企业联系人」两行偶尔白块 | 行根/内层容器 bg=ColorDrawable(#00000000) 透明占位（isNeutralColor alpha<20 返回 false 不清不守护），微信偶尔刷白 → 白块 | sanitizeRowNode/sanitizeContainerBg 对 alpha<20 的 ColorDrawable 也提前挂哨兵并登记 KIND_TRANSPARENT；行内清理节点登记不再限 depth≤2、页级容器清理全部登记（v2 iconfix 后） |
| 语音条发送瞬间露出原生绿气泡 ~375ms | 松手后微信先插入「空内容」语音条（text 空、声波图标未设、只有原生绿 StateListDrawable 背景），isVoiceBubble 要求 compoundDrawables 非空 → attach 时识别不到，要等 160ms 慢路径才替换（视频 24fps 实测 115~123 帧绿、124 帧变主题）。二次根因：微信对 androidx 全程序混淆，运行时 ScrollControlRecyclerView 的方法表里没有 addOnChildAttachStateChangeListener / bindViewHolder / onChildAttachedToWindow 原名，反射 Proxy 和 hookAllMethods 全落空（实测 0 触发） | 【已知bug/已搁置】voicefix4 已真机验证 0 帧绿（isVoiceBubble relaxed + ViewGroup.setOnHierarchyChangeListener 的 onChildViewAdded 同步回调、未布局时 post 补刷 + styleRow 去 avatar 依赖加布局守卫）；**按老大要求 2026-12-28 回退手机发布版到 iconfix2（不含此修复），计入已知 bug 搁置**。修复代码仍留在工作区 ChatBubbleModule.kt / HomePagesModule.kt（未提交），恢复时用当前代码重新构建 APK 即可 |
| 主题包超过 ~512KB 就传不到微信（导入限 600KB、查询应答 TransactionTooLargeException） | Binder 事务上限实测约 512KB：ACTION_QUERY_THEME 整包塞 Bundle >512KB 直接被系统丢弃；App 侧曾用 MAX_ZIP_BYTES=600KB 硬拦导入 | 移植 V1 三通道（v2 ziplimit）：① App 用 su 把 zip 原子复制（tmp+mv）到微信外置目录 `Android/data/com.tencent.mm/files/YuThemeCache/<id>.hctheme.zip`，微信进程直读（ConfigClient.requestThemeZip 主通道，复制完成后 App 再广播一次防竞态）；② 分片广播兜底（EXTRA_OFFSET/LENGTH/TOTAL，每片 384KB，ConfigSource.themeChunk）；③ 整包应答只对 ≤PUSH_ZIP_LIMIT(256KB) 生效（ThemeStore.pushableZip）。导入侧 600KB 限制已全部删除。**注意：整包应答路径永远不得放开大小限制，大包必须走文件/分片通道** |
| 开关开了没反应 | 开关依赖主题但主题没启用 | 设置页按「需启用主题 / 不依赖主题」分组，文案写清 |
| 热目录主题和 App 选择互相覆盖 | 两处都当「真相」 | 只有 App 选中的 id 是真相，热目录是主题来源之一 |
