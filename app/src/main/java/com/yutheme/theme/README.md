# theme — 主题数据层

把主题包变成引擎能直接用的像素级快照。依赖 `contract`。

| 文件 | 内容 |
|---|---|
| `ThemePack.kt` | zip 解析（`theme.json` + assets）、`Theme` token 访问器、`ThemeDefaults` 缺省值 |
| `ThemeSession.kt` | 一次构建、只读的运行时快照：颜色、`*Px` 尺寸、解码好的图标与气泡 |
| `DepthMode.kt` | 拟物立体模式枚举（token 取值） |
| `IconKeys.kt` `PanelKeys.kt` | 图标 key 清单 |
| `AuroraBuiltin.kt` | 内置 Aurora 包字节（生成物，勿手改） |

## 输入 / 输出
- 输入：主题包字节、density、effects、软件覆盖值。
- 输出：`ThemeSession`，供 `core` 各模块只读消费。

## 不变量
- `Theme.dp()` 返回裸 dp；`ThemeSession.*Px` 才是像素，模块不得再乘 density。
- 外观缺省值只放 `ThemeDefaults`；任何地方不写死颜色/尺寸。
- 改 `assets/themes/aurora.hctheme.zip` 后运行 `scripts/sync_builtin.py --write`。
