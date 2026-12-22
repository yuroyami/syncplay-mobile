package app.utils

import java.awt.Rectangle

private const val MIN_WINDOW_WIDTH = 800
private const val MIN_WINDOW_HEIGHT = 480

/**
 * Fits a saved window inside the display that holds the largest part of it. A second display can
 * sit left of or above the main one, so its coordinates can be negative. A window that touches no
 * display goes to the first of [displays].
 */
fun fitWindow(saved: Rectangle, displays: List<Rectangle>): Rectangle {
    val display = displays.maxByOrNull { it.overlapWith(saved) }
        ?: return Rectangle(saved.x, saved.y, saved.width.coerceAtLeast(MIN_WINDOW_WIDTH), saved.height.coerceAtLeast(MIN_WINDOW_HEIGHT))
    val width = saved.width.coerceAtMost(display.width).coerceAtLeast(MIN_WINDOW_WIDTH)
    val height = saved.height.coerceAtMost(display.height).coerceAtLeast(MIN_WINDOW_HEIGHT)
    return Rectangle(
        saved.x.coerceIn(display.x, display.x + (display.width - width).coerceAtLeast(0)),
        saved.y.coerceIn(display.y, display.y + (display.height - height).coerceAtLeast(0)),
        width,
        height,
    )
}

private fun Rectangle.overlapWith(other: Rectangle): Long {
    val shared = intersection(other)
    return if (shared.isEmpty) 0L else shared.width.toLong() * shared.height
}
