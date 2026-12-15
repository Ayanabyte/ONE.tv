package one.tv.system.preferences

import android.content.Context
import android.content.SharedPreferences

// Legacy filenames are part of the on-device format. Only edit individual keys.
object OnePreferences {
    @JvmStatic fun home(c:Context):SharedPreferences = c.getSharedPreferences("home_ui",Context.MODE_PRIVATE)
    @JvmStatic fun sources(c:Context):SharedPreferences = c.getSharedPreferences("sources",Context.MODE_PRIVATE)
    @JvmStatic fun updates(c:Context):SharedPreferences = c.getSharedPreferences("updates",Context.MODE_PRIVATE)
}
