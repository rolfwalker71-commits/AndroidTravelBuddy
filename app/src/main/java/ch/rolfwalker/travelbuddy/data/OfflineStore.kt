package ch.rolfwalker.travelbuddy.data

import ch.rolfwalker.travelbuddy.core.TBJson
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.serializer
import java.io.File

/**
 * Local cache for trips, today state, ledger and document files. Files live under
 * `files/TravelBuddy/Cache/<scope>`. Without network today/plan stay readable. Port of iOS `OfflineStore`.
 */
class OfflineStore(root: File, scope: String) {
    @Serializable
    private data class Entry(val savedAt: Long, val value: JsonElement)

    val directory: File = File(root, "TravelBuddy/Cache/" + scope.map { if (it.isLetterOrDigit() || it == '-' || it == '.') it else '_' }.joinToString("")).apply { mkdirs() }

    private fun file(name: String) = File(directory, name.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }.joinToString("") + ".json")

    @Synchronized
    fun <T> save(serializer: KSerializer<T>, value: T, name: String, savedAt: Long = System.currentTimeMillis()) {
        runCatching {
            val entry = Entry(savedAt, TBJson.encodeToJsonElement(serializer, value))
            val f = file(name)
            val tmp = File(f.path + ".tmp")
            tmp.writeText(TBJson.encodeToString(Entry.serializer(), entry))
            tmp.renameTo(f)
        }
    }

    @Synchronized
    fun <T> load(serializer: KSerializer<T>, name: String): Pair<T, Long>? = runCatching {
        val entry = TBJson.decodeFromString(Entry.serializer(), file(name).readText())
        TBJson.decodeFromJsonElement(serializer, entry.value) to entry.savedAt
    }.getOrNull()

    inline fun <reified T> save(value: T, name: String) = save(serializer<T>(), value, name)
    inline fun <reified T> load(name: String): Pair<T, Long>? = load(serializer<T>(), name)

    @Synchronized
    fun remove(name: String) { file(name).delete() }

    // MARK: Documents

    private val documentsDirectory: File get() = File(directory, "documents").apply { mkdirs() }

    /** Existing offline copy (any extension). */
    fun cachedDocument(id: Int): File? = documentsDirectory.listFiles()?.firstOrNull { it.nameWithoutExtension == "$id" }

    fun saveDocument(data: ByteArray, id: Int, fileName: String?, contentType: String?): File? {
        var ext = fileName?.substringAfterLast('.', "")?.lowercase().orEmpty()
        if (ext.isEmpty()) ext = when {
            contentType?.contains("pdf") == true -> "pdf"
            contentType?.contains("png") == true -> "png"
            contentType?.contains("jpeg") == true || contentType?.contains("jpg") == true -> "jpg"
            else -> ""
        }
        cachedDocument(id)?.delete()
        val target = File(documentsDirectory, "$id" + if (ext.isEmpty()) "" else ".$ext")
        return runCatching { target.writeBytes(data); target }.getOrNull()
    }

    fun removeDocuments(except: Set<Int>) {
        documentsDirectory.listFiles()?.forEach { f -> f.nameWithoutExtension.toIntOrNull()?.let { if (it !in except) f.delete() } }
    }

    @Synchronized
    fun clear() {
        directory.deleteRecursively()
        directory.mkdirs()
    }
}

object CacheKey {
    const val CATALOG = "catalog"
    const val TRIPS = "trips"
    const val INBOX = "inbox"
    fun trip(id: Int) = "trip-$id"
    fun today(tripID: Int) = "today-$tripID"
    fun ledger(id: Int) = "ledger-$id"
}
