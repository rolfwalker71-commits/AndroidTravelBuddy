package ch.rolfwalker.travelbuddy.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Catalog of event types (`shared/event-types.json`, server: `GET /v1/meta/event-types`).
// Types and fields are data, not code: a new field in the catalog appears in the form without an app update.

enum class FieldKind {
    TEXT, LONGTEXT, DATE, TIME, NUMBER, MONEY, SELECT, BOOL, AIRPORT, PLACE, PASSENGERS, PARTICIPANTS, PARTICIPANT, UNKNOWN;

    companion object {
        fun of(raw: String?): FieldKind = when (raw) {
            "text", null -> TEXT
            "longtext" -> LONGTEXT
            "date" -> DATE
            "time" -> TIME
            "number" -> NUMBER
            "money" -> MONEY
            "select" -> SELECT
            "bool" -> BOOL
            "airport" -> AIRPORT
            "place" -> PLACE
            "passengers" -> PASSENGERS
            "participants" -> PARTICIPANTS
            "participant" -> PARTICIPANT
            else -> UNKNOWN
        }
    }
}

data class CatalogField(
    val key: String,
    val label: String,
    val kind: FieldKind,
    val required: Boolean = false,
    val important: Boolean = false,
    /** Fixed choice; null with `select` and `options: "iana"` (zone list). */
    val options: List<String>? = null,
    val optionsAreZones: Boolean = false,
    val optionLabels: List<String>? = null,
    val placeholder: String? = null,
    val maxLength: Int? = null,
    val transform: String? = null,
    val pattern: String? = null,
    val unit: String? = null,
    val note: String? = null,
    /** Sub-fields (`passengers`). */
    val fields: List<CatalogField> = emptyList(),
) {
    /** Display text of a choice (`optionLabels` has the same order as `options`). */
    fun optionLabel(value: String): String {
        val i = options?.indexOf(value) ?: -1
        val labels = optionLabels ?: return value
        return if (i in labels.indices) labels[i] else value
    }

    companion object {
        fun parse(o: JsonObject): CatalogField? {
            val key = o["key"].str ?: return null
            val opts = o["options"]
            return CatalogField(
                key = key,
                label = o["label"].str ?: key,
                kind = FieldKind.of(o["kind"].str),
                required = o["required"].bool ?: false,
                important = o["important"].bool ?: false,
                options = (opts as? JsonArray)?.mapNotNull { it.str },
                optionsAreZones = (opts as? JsonPrimitive)?.str == "iana",
                optionLabels = (o["optionLabels"] as? JsonArray)?.mapNotNull { it.str },
                placeholder = o["placeholder"].str,
                maxLength = o["maxLength"].int,
                transform = o["transform"].str,
                pattern = o["pattern"].str,
                unit = o["unit"].str,
                note = o["note"].str,
                fields = (o["fields"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(::parse) } ?: emptyList(),
            )
        }
    }
}

data class CatalogSection(val id: String, val title: String, val fields: List<CatalogField>)

data class EventTypeDef(
    val id: String,
    val label: String,
    val icon: String,
    val color: String,
    val startLabel: String = "Beginn",
    val endLabel: String = "Ende",
    val titleHint: String? = null,
    val summary: List<String> = emptyList(),
    val sections: List<CatalogSection> = emptyList(),
    val extends: String? = null,
)

data class EventCatalog(
    val version: Int,
    val commonFields: List<CatalogField>,
    val types: List<EventTypeDef>,
    val aliases: Map<String, String> = emptyMap(),
) {
    /** Type for a server `id`; aliases resolved. Unknown types → null. */
    fun type(id: String?): EventTypeDef? {
        val trimmed = id?.trim() ?: return null
        types.firstOrNull { it.id == trimmed }?.let { return it }
        val alias = aliases[trimmed] ?: return null
        return types.firstOrNull { it.id == alias }
    }

    /** Like [type], but falls back to a neutral type so the UI never stays empty. */
    fun typeOrFallback(id: String?): EventTypeDef = type(id) ?: EventTypeDef(id ?: "Aufgabe", id ?: "Ereignis", "doc", "doc")

    fun fields(type: EventTypeDef): List<CatalogField> = type.sections.flatMap { it.fields }

    fun field(key: String, type: EventTypeDef): CatalogField? =
        fields(type).firstOrNull { it.key == key } ?: commonFields.firstOrNull { it.key == key }

    /** Column keys (common fields), everything else lives in `details`. */
    val commonKeys: Set<String> by lazy { commonFields.map { it.key }.toSet() }

    companion object {
        fun parse(text: String): EventCatalog? = try {
            val root = TBJson.parseToJsonElement(text) as? JsonObject ?: return null
            val common = (root["commonFields"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(CatalogField::parse) } ?: emptyList()
            val raw = (root["types"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(::parseType) } ?: emptyList()
            val aliases = (root["aliases"] as? JsonObject)?.mapNotNull { (k, v) -> v.str?.let { k to it } }?.toMap() ?: emptyMap()
            EventCatalog(root["version"].int ?: 1, common, resolveExtends(raw), aliases).takeIf { it.types.isNotEmpty() }
        } catch (_: Exception) { null }

        private fun parseType(o: JsonObject): EventTypeDef? {
            val id = o["id"].str ?: return null
            val sections = (o["sections"] as? JsonArray)?.mapNotNull { s ->
                val so = s as? JsonObject ?: return@mapNotNull null
                CatalogSection(so["id"].str ?: "", so["title"].str ?: "",
                    (so["fields"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(CatalogField::parse) } ?: emptyList())
            } ?: emptyList()
            return EventTypeDef(
                id = id, label = o["label"].str ?: id, icon = o["icon"].str ?: "doc", color = o["color"].str ?: "doc",
                startLabel = o["startLabel"].str ?: "Beginn", endLabel = o["endLabel"].str ?: "Ende",
                titleHint = o["titleHint"].str,
                summary = (o["summary"] as? JsonArray)?.mapNotNull { it.str } ?: emptyList(),
                sections = sections, extends = o["extends"].str,
            )
        }

        /** Types with `extends` take sections and summary of the base type when they have none. */
        private fun resolveExtends(types: List<EventTypeDef>): List<EventTypeDef> {
            val byId = types.associateBy { it.id }
            return types.map { t ->
                val base = t.extends?.let { byId[it] }
                if (base == null || t.sections.isNotEmpty()) t
                else t.copy(summary = t.summary.ifEmpty { base.summary }, sections = base.sections)
            }
        }

        /** Only when the resource is missing (misconfiguration). */
        val emergency = EventCatalog(
            1,
            listOf(
                CatalogField("title", "Titel", FieldKind.TEXT, required = true, important = true),
                CatalogField("startDate", "Beginn", FieldKind.DATE, important = true),
                CatalogField("startTime", "Uhrzeit Beginn", FieldKind.TIME, important = true),
                CatalogField("notes", "Notizen", FieldKind.LONGTEXT),
            ),
            listOf(EventTypeDef("Aufgabe", "Aufgabe", "task", "task")),
        )
    }
}

@Suppress("unused")
private fun unusedJson(e: JsonElement) = e
