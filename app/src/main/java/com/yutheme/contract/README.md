# contract — 契约层

模块 App 与微信进程之间的约定。**纯数据与常量**，不依赖 Android UI，不依赖本项目其它层。

| 文件 | 内容 |
|---|---|
| `BridgeProtocol.kt` | 广播 action、extra key、内置主题 id |
| `Config.kt` | 配置快照（两个进程传递的唯一配置结构） |
| `EffectFlags.kt` | 效果开关位掩码，App 与微信共用 |

## 规则
- 只能新增字段/常量（带默认值），不能改名、改类型、删除。
- 改 `Config` 字段时同步：`bridge/ConfigClient`（两处解析）、`bridge/ConfigReceiver`、`ui/App` 的 snapshot。
- 完整接口见 `docs/04-架构与接口.md` 第 3.1 节。
