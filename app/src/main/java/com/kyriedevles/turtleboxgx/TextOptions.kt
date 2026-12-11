package com.kyriedevles.turtleboxgx

/** Exact (unrounded) advance width of a string; Paint.measureText rounds up on some devices. */
fun exactWidth(p: android.graphics.Paint, s: String): Float =
    if (s.isEmpty()) 0f else p.getRunAdvance(s, 0, s.length, 0, s.length, false, s.length)
