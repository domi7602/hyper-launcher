package com.hyperlauncher.app

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Xml
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

/** Importiert einfache Icon-Packs mit appfilter.xml in den privaten App-Speicher. */
internal object IconPackRepository {
    private const val MAX_ENTRIES = 4000
    private const val MAX_TOTAL_BYTES = 128L * 1024L * 1024L
    private val allowedExtensions = setOf("png", "jpg", "jpeg", "webp")
    private val packIdPattern = Regex("^pack-[0-9]+$")

    private data class IconFile(val score: Int, val relativePath: String)

    fun importZip(context: Context, uri: Uri): JSONObject {
        val packsDir = File(context.filesDir, "icon-packs").apply { mkdirs() }
        val id = "pack-${System.currentTimeMillis()}"
        val temporary = File(packsDir, ".$id.tmp")
        val destination = File(packsDir, id)
        if (temporary.exists()) temporary.deleteRecursively()
        temporary.mkdirs()
        var totalBytes = 0L
        var entries = 0
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                ZipInputStream(input).use { zip ->
                    var entry: ZipEntry? = zip.nextEntry
                    while (entry != null) {
                        entries++
                        if (entries > MAX_ENTRIES) throw IOException("Zu viele Dateien im Icon-Pack")
                        val relative = safeRelativePath(entry.name)
                        if (relative.isNotEmpty()) {
                            val target = File(temporary, relative)
                            if (entry.isDirectory) {
                                target.mkdirs()
                            } else {
                                target.parentFile?.mkdirs()
                                target.outputStream().use { output ->
                                    val buffer = ByteArray(16 * 1024)
                                    var read: Int
                                    while (zip.read(buffer).also { read = it } >= 0) {
                                        if (read == 0) continue
                                        totalBytes += read
                                        if (totalBytes > MAX_TOTAL_BYTES) {
                                            throw IOException("Icon-Pack ist zu groß")
                                        }
                                        output.write(buffer, 0, read)
                                    }
                                }
                            }
                        }
                        zip.closeEntry()
                        entry = zip.nextEntry
                    }
                }
            } ?: throw IOException("Icon-Pack konnte nicht gelesen werden")

            val appFilter = temporary.walkTopDown()
                .firstOrNull { it.isFile && it.name.equals("appfilter.xml", ignoreCase = true) }
                ?: throw IOException("appfilter.xml fehlt")
            val iconFiles = temporary.walkTopDown()
                .filter { it.isFile && it.extension.lowercase() in allowedExtensions }
                .mapNotNull { file ->
                    val relative = file.relativeTo(temporary).invariantSeparatorsPath
                    val density = file.parentFile?.name.orEmpty()
                    IconFile(densityScore(density), relative) to file.nameWithoutExtension
                }
                .groupBy({ it.second }, { it.first })
                .mapValues { (_, values) -> values.maxByOrNull { it.score } }
            val mappings = JSONObject()
            parseAppFilter(appFilter) { component, drawable ->
                val icon = iconFiles[drawable] ?: return@parseAppFilter
                mappings.put(component, icon.relativePath)
            }
            if (mappings.length() == 0) throw IOException("Keine verwertbaren Icon-Zuordnungen")

            val name = queryDisplayName(context, uri)?.substringBeforeLast('.')?.take(80)
                ?: "Icon-Pack $id"
            val metadata = JSONObject()
                .put("id", id)
                .put("name", name)
                .put("mappings", mappings)
            File(temporary, "pack.json").writeText(metadata.toString(2))
            if (destination.exists()) destination.deleteRecursively()
            if (!temporary.renameTo(destination)) throw IOException("Icon-Pack konnte nicht gespeichert werden")
            return JSONObject()
                .put("id", id)
                .put("name", name)
                .put("icons", mappings.length())
        } catch (error: Exception) {
            temporary.deleteRecursively()
            throw error
        }
    }

    fun list(context: Context): JSONArray {
        val result = JSONArray()
        val root = File(context.filesDir, "icon-packs")
        if (!root.isDirectory) return result
        root.listFiles()?.sortedByDescending { it.name }?.forEach { dir ->
            if (!dir.isDirectory || !packIdPattern.matches(dir.name)) return@forEach
            val metadata = File(dir, "pack.json")
            if (!metadata.isFile) return@forEach
            runCatching {
                val json = JSONObject(metadata.readText())
                result.put(JSONObject()
                    .put("id", json.optString("id", dir.name))
                    .put("name", json.optString("name", dir.name))
                    .put("icons", json.optJSONObject("mappings")?.length() ?: 0))
            }
        }
        return result
    }

    fun delete(context: Context, id: String): Boolean {
        if (!packIdPattern.matches(id)) return false
        return File(context.filesDir, "icon-packs/$id").deleteRecursively()
    }

    // pack.json-Zuordnungen einmal cachen statt pro App und Katalog-Lauf neu zu parsen.
    private val packCacheLock = Any()
    private var cachedPackId: String? = null
    private var cachedModified = -1L
    private var cachedMappings: JSONObject? = null

    private fun mappingsFor(root: File, packId: String): JSONObject? = synchronized(packCacheLock) {
        val metadata = File(root, "pack.json")
        if (!metadata.isFile) return@synchronized null
        val modified = metadata.lastModified()
        if (packId == cachedPackId && modified == cachedModified) {
            return@synchronized cachedMappings
        }
        val mappings = runCatching {
            JSONObject(metadata.readText()).getJSONObject("mappings")
        }.getOrNull() ?: return@synchronized null
        cachedPackId = packId
        cachedModified = modified
        cachedMappings = mappings
        mappings
    }

    fun resolve(context: Context, packId: String, component: String): File? {
        if (!packIdPattern.matches(packId)) return null
        val root = File(context.filesDir, "icon-packs/$packId")
        val mappings = mappingsFor(root, packId) ?: return null
        val normalized = component.substringBefore('@')
        val relative = mappings.optString(normalized)
            .ifBlank { mappings.optString(normalized.substringBefore('/') + "/*") }
        if (relative.isBlank()) return null
        val file = File(root, safeRelativePath(relative))
        return file.takeIf { it.isFile }
    }

    private fun parseAppFilter(file: File, onMapping: (String, String) -> Unit) {
        file.inputStream().use { input ->
            val parser = Xml.newPullParser()
            parser.setInput(input, null)
            var event = parser.eventType
            while (event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                if (event == org.xmlpull.v1.XmlPullParser.START_TAG && parser.name == "item") {
                    val raw = parser.getAttributeValue(null, "component").orEmpty()
                    val component = when {
                        raw.startsWith("ComponentInfo{") && raw.endsWith("}") ->
                            raw.removePrefix("ComponentInfo{").removeSuffix("}")
                        else -> raw
                    }
                    val drawable = parser.getAttributeValue(null, "drawable").orEmpty()
                    if (component.contains('/') && drawable.isNotBlank()) onMapping(component, drawable)
                }
                event = parser.next()
            }
        }
    }

    private fun safeRelativePath(raw: String): String {
        val normalized = raw.replace('\\', '/').trimStart('/')
        if (normalized.isEmpty()) return ""
        val parts = normalized.split('/')
        if (parts.any { it == ".." || it == "." || it.contains(':') }) {
            throw IOException("Ungültiger Pfad im Icon-Pack")
        }
        return parts.joinToString("/")
    }

    private fun densityScore(name: String): Int = when {
        name.contains("xxxhdpi", ignoreCase = true) -> 5
        name.contains("xxhdpi", ignoreCase = true) -> 4
        name.contains("xhdpi", ignoreCase = true) -> 3
        name.contains("hdpi", ignoreCase = true) -> 2
        name.contains("mdpi", ignoreCase = true) -> 1
        else -> 0
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        if (uri.scheme == "content") {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor: Cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst()) return cursor.getString(index)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }
}