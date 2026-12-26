package com.yutheme.ui

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 模块 App 侧操作日志（环形缓冲 240 条；日志 Tab 展示 / 复制）。 */
object AppLog {
    private const val MAX = 240
    private val list = ArrayDeque<Entry>()
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)

    data class Entry(val time: Long, val level: String, val tag: String, val msg: String) {
        fun format(): String = "${fmt.format(Date(time))} $level/$tag  $msg"
    }

    fun i(tag: String, msg: String) = add("I", tag, msg)
    fun w(tag: String, msg: String) = add("W", tag, msg)
    fun e(tag: String, msg: String, t: Throwable? = null) =
        add("E", tag, if (t == null) msg else "$msg: ${t.message ?: t.javaClass.simpleName}")

    private fun add(level: String, tag: String, msg: String) {
        synchronized(list) {
            list.addLast(Entry(System.currentTimeMillis(), level, tag, msg))
            while (list.size > MAX) list.removeFirst()
        }
    }

    fun snapshot(): List<Entry> = synchronized(list) { list.toList() }

    fun clear() = synchronized(list) { list.clear() }
}
