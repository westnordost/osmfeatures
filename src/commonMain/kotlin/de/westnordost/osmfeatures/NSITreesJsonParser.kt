package de.westnordost.osmfeatures

import kotlinx.io.Source
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.*
import kotlinx.serialization.json.io.decodeFromSource

/**
 * [mainTag] is the wikidata tag used by items in that tree (e.g. `brand:wikidata` for brands).
 * [primaryName] and [alternateName] match the name-like tags whose values become search terms. */
internal data class NsiTree(
    val mainTag: String,
    val primaryName: Regex,
    val alternateName: Regex
)

/**
 * Parses [trees.json](https://cdn.jsdelivr.net/npm/name-suggestion-index@latest/dist/json/trees.json)
 * from the name suggestion index (NSI)
 */
internal class NSITreesJsonParser {

    @OptIn(ExperimentalSerializationApi::class)
    fun parse(source: Source): Map<String, NsiTree> =
        parse(Json.decodeFromSource<JsonObject>(source))

    fun parse(content: String): Map<String, NsiTree> =
        parse(Json.decodeFromString<JsonObject>(content))

    private fun parse(json: JsonObject): Map<String, NsiTree> {
        val trees = json["trees"]?.jsonObject ?: return emptyMap()
        val result = HashMap<String, NsiTree>()
        for ((name, element) in trees) {
            val obj = element.jsonObject
            val mainTag = obj["mainTag"]?.jsonPrimitive?.contentOrNull ?: continue
            val nameTags = obj["nameTags"]?.jsonObject ?: continue
            val primary = nameTags["primary"]?.jsonPrimitive?.contentOrNull ?: continue
            val alternate = nameTags["alternate"]?.jsonPrimitive?.contentOrNull ?: continue
            result[name] = NsiTree(
                mainTag = mainTag,
                primaryName = Regex(primary, RegexOption.IGNORE_CASE),
                alternateName = Regex(alternate, RegexOption.IGNORE_CASE)
            )
        }
        return result
    }
}
