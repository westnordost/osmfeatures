package de.westnordost.osmfeatures

import kotlinx.io.Source
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.io.decodeFromSource

/**
 * Parses [dissolved.json](https://cdn.jsdelivr.net/npm/name-suggestion-index@latest/dist/wikidata/dissolved.json)
 * from the name suggestion index (NSI) into a set of NSI item ids that are dissolved
 */
internal class NSIDissolvedJsonParser {

    @OptIn(ExperimentalSerializationApi::class)
    fun parse(source: Source): Set<String> =
        parse(Json.decodeFromSource<JsonObject>(source))

    fun parse(content: String): Set<String> =
        parse(Json.decodeFromString<JsonObject>(content))

    private fun parse(json: JsonObject): Set<String> =
        json["dissolved"]?.jsonObject?.keys ?: emptySet()
}
