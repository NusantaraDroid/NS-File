package com.example.nsfile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

/** style menentukan aturan pewarnaan; "doc" hanya punya ikon. Warna ikon mengikuti GitHub Linguist. */
class Lang(val label: String, val color: Long, val style: String = "c", keywords: String = "") {
    val words = keywords.split(' ').toSet()
}

private const val JS = "const let var function return if else for while do switch case break continue new class extends " +
    "import export from default async await try catch finally throw typeof instanceof this super null undefined true false " +
    "interface type enum implements public private protected readonly"
private const val JVM = "package import class interface object fun val var public private protected static final void int " +
    "long float double boolean char byte short return if else when for while do switch case break continue new this super " +
    "null true false try catch finally throw throws extends implements override data sealed companion suspend enum abstract"
private const val C = "include define ifdef ifndef endif int long short char float double void unsigned signed struct union " +
    "enum typedef static const extern return if else for while do switch case break continue sizeof class public private " +
    "protected virtual template typename namespace using new delete auto bool true false nullptr NULL string var async await"
private const val SH = "if then else elif fi for in do done while case esac function return export local echo exit set cd"

private val LANGS: Map<String, Lang> = buildMap {
    fun add(exts: String, lang: Lang) = exts.split(' ').forEach { put(it, lang) }
    add("js mjs cjs", Lang("JS", 0xFFF1E05A, keywords = JS))
    add("jsx", Lang("JSX", 0xFFF1E05A, keywords = JS))
    add("ts", Lang("TS", 0xFF3178C6, keywords = JS))
    add("tsx", Lang("TSX", 0xFF3178C6, keywords = JS))
    add("py pyw", Lang("PY", 0xFF3572A5, "hash", "def class return if elif else for while in not and or is import from as " +
        "try except finally raise with lambda yield pass break continue global None True False async await self"))
    add("java", Lang("JAVA", 0xFFB07219, keywords = JVM))
    add("kt kts", Lang("KT", 0xFFA97BFF, keywords = JVM))
    add("gradle", Lang("GDL", 0xFF02303A, keywords = JVM))
    add("rs", Lang("RS", 0xFFDEA584, keywords = "fn let mut pub struct enum impl trait use mod crate self Self match if " +
        "else for while loop in return break continue const static move ref where async await unsafe dyn true false"))
    add("go", Lang("GO", 0xFF00ADD8, keywords = "package import func var const type struct interface map chan go defer " +
        "return if else for range switch case break continue default select nil true false"))
    add("c h", Lang("C", 0xFF555555, keywords = C))
    add("cpp cc cxx hpp", Lang("C++", 0xFFF34B7D, keywords = C))
    add("cs", Lang("C#", 0xFF178600, keywords = "$C $JVM"))
    add("swift", Lang("SW", 0xFFF05138, keywords = "func let var class struct enum protocol extension import return if " +
        "else guard for in while switch case break self nil true false init throws try catch"))
    add("dart", Lang("DART", 0xFF00B4AB, keywords = "$JVM const async await late required extends with"))
    add("php", Lang("PHP", 0xFF4F5D95, "php", "$JS echo function foreach as use namespace require include"))
    add("rb", Lang("RB", 0xFF701516, "hash", "def end class module if elsif else unless while do return require nil true false self yield"))
    add("sh bash zsh", Lang("SH", 0xFF89E051, "hash", SH))
    add("ps1", Lang("PS", 0xFF012456, "hash", SH))
    add("bat cmd", Lang("BAT", 0xFFC1F12E, "plain"))
    add("lua", Lang("LUA", 0xFF000080, "dash", "local function end if then else elseif for while do return nil true false and or not"))
    add("sql", Lang("SQL", 0xFFE38C00, "sql", "select from where insert into values update set delete create table drop " +
        "alter join left right inner on group by order having limit and or not null as distinct primary key"))
    add("r", Lang("R", 0xFF198CE7, "hash", "function if else for while return TRUE FALSE NULL library"))
    add("pl", Lang("PL", 0xFF0298C3, "hash", "my sub use if elsif else for foreach while return"))
    add("html htm", Lang("HTML", 0xFFE34C26, "xml"))
    add("xml", Lang("XML", 0xFF0060AC, "xml"))
    add("svg", Lang("SVG", 0xFFFF9900, "xml"))
    add("vue", Lang("VUE", 0xFF41B883, "xml"))
    add("css", Lang("CSS", 0xFF663399, "css"))
    add("scss sass less", Lang("SCSS", 0xFFC6538C, "css"))
    add("json", Lang("{ }", 0xFF292929, "json", "true false null"))
    add("yml yaml", Lang("YML", 0xFFCB171E, "hash", "true false null"))
    add("toml", Lang("TOML", 0xFF9C4221, "hash", "true false"))
    add("ini cfg conf properties prop env", Lang("CFG", 0xFF6D8086, "hash", "true false"))
    add("gitignore", Lang("GIT", 0xFFF05032, "hash"))
    add("dockerfile", Lang("DOCK", 0xFF384D54, "hash", "FROM RUN CMD COPY ADD ENV ARG WORKDIR EXPOSE ENTRYPOINT USER VOLUME"))
    add("makefile", Lang("MAKE", 0xFF427819, "hash", SH))
    add("smali", Lang("SMALI", 0xFF6D4C41, "hash"))
    add("md", Lang("MD", 0xFF083FA1, "md"))
    add("txt log", Lang("TXT", 0xFF6E7781, "plain"))
    add("csv", Lang("CSV", 0xFF237346, "plain"))
    add("srt vtt", Lang("SUB", 0xFF5E5CE6, "plain"))
    add("pdf", Lang("PDF", 0xFFD93025, "doc"))
    add("doc docx odt", Lang("DOC", 0xFF2B579A, "doc"))
    add("xls xlsx ods", Lang("XLS", 0xFF217346, "doc"))
    add("ppt pptx odp", Lang("PPT", 0xFFD24726, "doc"))
    add("epub", Lang("EPUB", 0xFF5A8F29, "doc"))
    add("apk apks xapk apkm", Lang("APK", 0xFF3DDC84, "doc"))
    add("zip rar 7z tar gz bz2 xz tgz", Lang("ZIP", 0xFFB58900, "doc"))
    add("jar aar", Lang("JAR", 0xFFB07219, "doc"))
}

/** Nama tanpa titik (Dockerfile, Makefile) dicocokkan utuh. */
fun langOf(name: String): Lang? = LANGS[name.lowercase().substringAfterLast('.')]

@Composable
fun Badge(lang: Lang, size: Dp) {
    // Warna bahasa diredam agar tidak mencolok.
    val bg = lerp(Color(lang.color), Color(0xFF6E6E73), .5f)
    Box(Modifier.size(size).clip(RoundedCornerShape(size * .24f)).background(bg), contentAlignment = Alignment.Center) {
        Text(lang.label, color = if (bg.luminance() > .3f) Color.Black else Color.White, softWrap = false,
            fontSize = (size.value * if (lang.label.length > 3) .23f else .32f).sp, fontWeight = FontWeight.Bold)
    }
}

private const val STR = """(?:"[^"\\\n]*+(?:\\.[^"\\\n]*+)*+"|'[^'\\\n]*+(?:\\.[^'\\\n]*+)*+'|`[^`]*`)"""
private val rules = HashMap<String, Regex>()

private fun rule(style: String) = rules.getOrPut(style) {
    val comment = when (style) {
        "c" -> """//[^\n]*|/\*[\s\S]*?\*/"""
        "php" -> """//[^\n]*|#[^\n]*|/\*[\s\S]*?\*/"""
        "hash" -> """#[^\n]*"""
        "sql", "dash" -> """--[^\n]*"""
        "css" -> """/\*[\s\S]*?\*/"""
        "xml" -> """<!--[\s\S]*?-->"""
        else -> "(?!x)x"
    }
    val string = when (style) {
        "xml" -> """(?<==)(?:"[^"]*"|'[^']*')"""
        "md" -> """`[^`\n]+`"""
        "hash" -> """(?:"{3}[\s\S]*?"{3})|$STR"""
        else -> STR
    }
    val number = if (style == "css") """#[0-9a-fA-F]{3,8}|\b\d[\w.%]*""" else if (style == "md") "(?!x)x" else """\b\d[\w.]*"""
    val word = when (style) {
        "xml" -> """</?[A-Za-z][\w:.-]*|/?>|[\w:-]+(?==)"""
        "md" -> """^#{1,6} [^\n]*"""
        "css" -> """[A-Za-z_-][\w-]*"""
        else -> """[A-Za-z_]\w*"""
    }
    Regex("($comment)|($string)|($number)|($word)", RegexOption.MULTILINE)
}

/** Palet mengikuti tema VS Code Dark+ / Light+. */
fun highlight(text: String, lang: Lang?, dark: Boolean): AnnotatedString = buildAnnotatedString {
    append(text)
    if (lang == null || lang.style == "plain" || lang.style == "doc") return@buildAnnotatedString
    fun c(d: Long, l: Long) = SpanStyle(color = Color(if (dark) d else l))
    val comment = c(0xFF6A9955, 0xFF008000)
    val string = c(0xFFCE9178, 0xFFA31515)
    val number = c(0xFFB5CEA8, 0xFF098658)
    val keyword = c(0xFF569CD6, 0xFF0000FF)
    val function = c(0xFFDCDCAA, 0xFF795E26)
    val type = c(0xFF4EC9B0, 0xFF267F99)
    val attr = c(0xFF9CDCFE, 0xFFC50000)
    fun next(at: Int): Char? {
        var i = at
        while (i < text.length && text[i] == ' ') i++
        return text.getOrNull(i)
    }
    for (m in rule(lang.style).findAll(text)) {
        val v = m.value
        val end = m.range.last + 1
        val span = when {
            m.groups[1] != null -> comment
            m.groups[2] != null -> if (lang.style == "json" && next(end) == ':') attr else string
            m.groups[3] != null -> number
            lang.style == "md" -> keyword
            lang.style == "xml" -> if (v.startsWith("<") || v.endsWith(">")) keyword else attr
            (if (lang.style == "sql") v.lowercase() else v) in lang.words -> keyword
            lang.style == "css" || lang.style == "hash" && next(end) == '=' -> if (next(end) == ':' || next(end) == '=') attr else null
            next(end) == ':' && lang.style == "hash" && lang.label == "YML" -> attr
            next(end) == '(' -> function
            v[0].isUpperCase() -> type
            else -> null
        }
        if (span != null) addStyle(span, m.range.first, end)
    }
}
