package com.venice.bbauto

import android.content.Context
import android.graphics.RectF

object Calib {
    private fun sp(c: Context) = c.getSharedPreferences("cal", Context.MODE_PRIVATE)

    fun saveBoard(c: Context, r: RectF) = sp(c).edit()
        .putFloat("bl", r.left).putFloat("bt", r.top).putFloat("br", r.right).putFloat("bb", r.bottom).apply()

    fun saveTray(c: Context, r: RectF) = sp(c).edit()
        .putFloat("tl", r.left).putFloat("tt", r.top).putFloat("tr", r.right).putFloat("tb", r.bottom).apply()

    fun board(c: Context): RectF? {
        val p = sp(c)
        if (!p.contains("bl")) return null
        return RectF(p.getFloat("bl", 0f), p.getFloat("bt", 0f), p.getFloat("br", 0f), p.getFloat("bb", 0f))
    }

    fun tray(c: Context): RectF? {
        val p = sp(c)
        if (!p.contains("tl")) return null
        return RectF(p.getFloat("tl", 0f), p.getFloat("tt", 0f), p.getFloat("tr", 0f), p.getFloat("tb", 0f))
    }
}
