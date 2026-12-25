package id.web.azx.nsfile.core

import android.content.Context

class Prefs(context: Context) {
    private val p = context.getSharedPreferences("nsfile", Context.MODE_PRIVATE)

    var showHidden: Boolean get() = p.getBoolean("hidden", false); set(v) = p.edit().putBoolean("hidden", v).apply()
    var sortBy: Int get() = p.getInt("sort", 0); set(v) = p.edit().putInt("sort", v).apply()
    var sortDesc: Boolean get() = p.getBoolean("desc", false); set(v) = p.edit().putBoolean("desc", v).apply()
    var grid: Boolean get() = p.getBoolean("grid", false); set(v) = p.edit().putBoolean("grid", v).apply()
    var useTrash: Boolean get() = p.getBoolean("trash", true); set(v) = p.edit().putBoolean("trash", v).apply()
    var theme: Int get() = p.getInt("theme", 1); set(v) = p.edit().putInt("theme", v).apply()
    var useRoot: Boolean get() = p.getBoolean("root", false); set(v) = p.edit().putBoolean("root", v).apply()
    var adbAuto: Boolean get() = p.getBoolean("adbAuto", false); set(v) = p.edit().putBoolean("adbAuto", v).apply()
    var editorWrap: Boolean get() = p.getBoolean("wrap", true); set(v) = p.edit().putBoolean("wrap", v).apply()
    /** Ukuran per kategori dari hitungan terakhir, agar kartu beranda langsung terisi. */
    var usage: LongArray?
        get() = p.getString("usage", null)?.split(',')?.mapNotNull { it.toLongOrNull() }?.toLongArray()
            ?.takeIf { it.size == 7 }
        set(v) = p.edit().putString("usage", v?.joinToString(",")).apply()
    var bookmarks: Set<String>
        get() = p.getStringSet("marks", emptySet())!!.toSet()
        set(v) = p.edit().putStringSet("marks", v).apply()
}
