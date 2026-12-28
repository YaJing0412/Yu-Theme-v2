package com.yutheme.theme

/**
 * 拟物立体模式：由主题 token `depthMode` / `depthTargets` 决定（取值 off / raised / inset）。
 * 定义在本层是因为它是主题包格式的取值；core 层的 NeumorphicPainter 只读取、不定义。
 */
enum class DepthMode { OFF, RAISED, INSET }
