package com.braviafamily.tv.remote

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import com.braviafamily.tv.*

fun shortcut(code: Int, keys: List<String>): String? = when (code) {
    KeyEvent.KEYCODE_PROG_RED -> keys[0]
    KeyEvent.KEYCODE_PROG_GREEN -> keys[1]
    KeyEvent.KEYCODE_PROG_YELLOW -> keys[2]
    KeyEvent.KEYCODE_PROG_BLUE -> keys[3]
    else -> null
}?.takeIf { it.isNotBlank() }

// Each input path tracks its own down/up pairs. When the service consumes a
// physical key it will never reach Activity.dispatchKeyEvent.
class ColorKeyHandler(private val dispatch: (String) -> Boolean) {
    private val held = mutableSetOf<Int>()
    fun clear() = held.clear()

    fun handle(code: Int, action: Int, repeat: Int, keys: List<String>): Boolean {
        if (action == KeyEvent.ACTION_UP) return held.remove(code)
        if (action != KeyEvent.ACTION_DOWN || repeat > 0) return code in held
        val route = shortcut(code, keys) ?: return false
        if (!dispatch(route)) return false
        held.add(code)
        return true
    }
}

class RemoteShortcutAccessibilityService : AccessibilityService() {
    private val handler = ColorKeyHandler { route ->
        val app = application as BraviaFamilyApp
        runCatching {
            if (route == "tv") app.hdmi.launch()
            else startActivity(Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra("route", route))
            Log.i("FamilyShortcuts", "service -> $route")
        }.isSuccess
    }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = handler.clear()
    override fun onKeyEvent(event: KeyEvent): Boolean {
        val keys = (application as BraviaFamilyApp).settings.current.value.keys
        return handler.handle(event.keyCode, event.action, event.repeatCount, keys)
    }
}
