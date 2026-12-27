# bridge — 进程间桥

模块 App 与微信进程只通过这里的显式有序广播通信。依赖 `contract`。

| 文件 | 进程 | 内容 |
|---|---|---|
| `ConfigClient.kt` | 微信 | 接收配置推送、回查配置、索取主题 zip；负责覆盖值钳制 |
| `ConfigSource.kt` | App | 数据源接口（配置快照 / 主题字节 / 心跳） |
| `ConfigServer.kt` | App | 数据源登记处 |
| `ConfigReceiver.kt` | App | 广播应答器，只做协议翻译 |

## 输入 / 输出
- 微信侧输出：`Listener.onConfig(Config)`、`Listener.onThemeZip(id, bytes)`。
- App 侧输入：`ConfigSource`，由 `com.yutheme.App` 在进程启动时注入（界面没打开也要能应答）。

## 不变量
- 本层不得依赖 `core` / `ui`。需要新数据时加到 `ConfigSource`，由上层实现。
- `ConfigClient` 的推送与回查两条路径都要解析全部字段。
