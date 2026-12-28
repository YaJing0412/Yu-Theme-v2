package com.yutheme.bridge

/**
 * 桥的 App 侧数据源登记处。App 进程启动时（[com.yutheme.App]）把 ui 层的实现放进来，
 * 之后 [ConfigReceiver] 每次收到微信查询都从这里取。
 *
 * 之所以用登记而不是直接引用：BroadcastReceiver 由系统实例化，没有构造注入点；
 * 而桥这一层不允许反向依赖 ui 层（见 docs/04-架构与接口.md 的依赖规则）。
 */
object ConfigServer {
    @Volatile
    var source: ConfigSource? = null
}
