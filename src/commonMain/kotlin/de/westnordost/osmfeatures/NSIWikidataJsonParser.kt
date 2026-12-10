package de.westnordost.osmfeatures

import kotlinx.io.Source
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.*
import kotlinx.serialization.json.io.decodeFromSource

/**
 * Parses [wikidata.json](https://cdn.jsdelivr.net/npm/name-suggestion-index@latest/dist/wikidata/wikidata.json)
 * from the name suggestion index (NSI) into a map of Wikidata QID to a logo image URL.
 *
 * Only the QID and a logo URL are read, so consumers who do not want to ship the full (~12 MB)
 * `wikidata.json` may strip it down to just the `wikidata.<QID>.logos` entries beforehand.
 *
 * The logo selection prefers the logo from Wikimedia Commons.
 */
internal class NSIWikidataJsonParser {

    @OptIn(ExperimentalSerializationApi::class)
    fun parse(source: Source): Map<String, String> =
        parse(Json.decodeFromSource<JsonObject>(source))

    fun parse(content: String): Map<String, String> =
        parse(Json.decodeFromString<JsonObject>(content))

    private fun parse(json: JsonObject): Map<String, String> {
        val wikidata = json["wikidata"]?.jsonObject ?: return emptyMap()
        val result = HashMap<String, String>()
        for ((qid, element) in wikidata) {
            val logos = element.jsonObject["logos"]?.jsonObject ?: continue
            val facebook = logos["facebook"]?.jsonPrimitive?.contentOrNull
            val commons = logos["wikidata"]?.jsonPrimitive?.contentOrNull
            val url = commons ?: facebook ?: continue
            result[qid] = url
        }
        return result
    }
}
