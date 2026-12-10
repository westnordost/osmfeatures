package de.westnordost.osmfeatures

import kotlinx.io.Source
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.*
import kotlinx.serialization.json.io.decodeFromSource
import kotlin.collections.component1
import kotlin.collections.component2
import kotlin.collections.iterator

/**
 * Parses [nsi.json](https://cdn.jsdelivr.net/npm/name-suggestion-index@latest/dist/json/nsi.json)
 * from the name suggestion index (NSI) into a list of Features.
 *
 * The NSI only defines the brand/operator/network-specific data (name, tags, location). The
 * category it belongs to (e.g. `amenity=fast_food`) is described by an iD preset, which supplies
 * the geometry, icon and the tags that identify the category. So, the already parsed [idPresets]
 * are required as input. Furthermore, the per-tree configuration [trees] (see [NSITreesJsonParser])
 * is required. Optionally, [dissolvedItemIds] (see [NSIDissolvedJsonParser]) marks dissolved
 * businesses as not searchable and [wikidataLogos] (see [NSIWikidataJsonParser]) supplies the
 * [Feature.imageURL] logo for each brand's Wikidata QID.
 *
 * This mirrors what the NSI's own `buildIDPresets` does when it generates iD-format presets, see
 * https://github.com/osmlab/name-suggestion-index/blob/main/lib/presets_id.ts
 * I.e. this parser is somewhat of a port of that TypeScript function.
 */
internal class NSIPresetsJsonParser(
    private val idPresets: Map<String, BaseFeature>,
    private val trees: Map<String, NsiTree>,
    private val dissolvedItemIds: Set<String> = emptySet(),
    private val wikidataLogos: Map<String, String> = emptyMap()
) {

    @OptIn(ExperimentalSerializationApi::class)
    fun parse(source: Source): List<BaseFeature> =
        parse(Json.decodeFromSource<JsonObject>(source))

    fun parse(content: String): List<BaseFeature> =
        parse(Json.decodeFromString<JsonObject>(content))

    private fun parse(json: JsonObject): List<BaseFeature> {
        val nsi = json["nsi"]?.jsonObject ?: return emptyList()
        val result = ArrayList<BaseFeature>()
        for ((tkv, categoryElement) in nsi) {
            val category = categoryElement.jsonObject
            val items = category["items"]?.jsonArray
            if (items.isNullOrEmpty()) continue

            // e.g. brands/shop/bicycle
            val parts = tkv.split('/')
            if (parts.size != 3) continue
            // e.g. t = brands, k = shop, v = bicycle
            val (t, k, v) = parts
            val tree = trees[t] ?: continue
            val kv = "$k/$v"

            val properties = category["properties"]?.jsonObject
            val categoryPreserveTags = properties
                ?.get("preserveTags")?.jsonArray
                ?.map { Regex(it.jsonPrimitive.content) }

            // Name patterns that must not be matched in this category (generic or overly-common
            // names). Applied to the name-like tag values only.
            val categoryExclude = properties
                ?.get("exclude")?.jsonObject
                ?.let { exclude ->
                    val patterns =
                        (exclude["generic"]?.jsonArray ?: emptyList()) +
                        (exclude["named"]?.jsonArray ?: emptyList())
                    patterns.map { Regex(it.jsonPrimitive.content, RegexOption.IGNORE_CASE) }
                } ?: emptyList()

            // Ferry hack! ⛴ transit/route/ferry exists as two iD presets: `type/route/ferry`
            // (a relation) and `route/ferry` (a way), so each item is generated twice.
            if (tkv == "transit/route/ferry") {
                val parentPresets = idPresets.filterKeys { it.startsWith("route/ferry") }
                for (itemElement in items) {
                    val feature = parseItem(itemElement.jsonObject, k, tree, parentPresets, categoryPreserveTags, categoryExclude)
                    if (feature != null) result.add(feature)
                }
            }
            // ferry hack end

            val presetPath = when {
                k == "route" -> "type/route/$v"
                else -> PRESET_PATH_OVERRIDES[kv] ?: kv
            }
            val parentPresets = idPresets.filterKeys { it.startsWith(presetPath) }
            for (itemElement in items) {
                val feature = parseItem(itemElement.jsonObject, k, tree, parentPresets, categoryPreserveTags, categoryExclude)
                if (feature != null) result.add(feature)
            }
        }
        return result
    }

    private fun parseItem(
        item: JsonObject,
        k: String,
        tree: NsiTree,
        parentPresets: Map<String, BaseFeature>,
        categoryPreserveTags: List<Regex>?,
        categoryExclude: List<Regex>
    ): BaseFeature? {
        val itemId = item["id"]?.jsonPrimitive?.contentOrNull ?: return null
        val tags = item["tags"]?.jsonObject?.mapValues { it.value.jsonPrimitive.content }
            ?: return null

        // The wikidata tag is the canonical identity of the brand. Items without a valid QID on
        // the tree's main tag are "incomplete" and cannot be matched precisely -> skip them.
        // At least that's what `buildIDPresets` does, too.
        val qid = tags[tree.mainTag]
        if (qid == null || !QID.matches(qid)) return null

        // Sometimes we can choose a more specific iD preset than `key/value`,
        // otherwise fall back to a generic like `amenity/yes`, `shop/yes`.
        val (presetId, preset) = parentPresets.pickBest(tags) ?: (k to idPresets[k])
        if (preset == null) return null

        val targetTags = LinkedHashMap<String, String>()
        targetTags[tree.mainTag] = qid
        for ((presetKey, presetValue) in preset.tags) {
            targetTags[presetKey] = tags[presetKey] ?: presetValue
        }

        val displayName = item["displayName"]?.jsonPrimitive?.contentOrNull ?: return null
        val terms = collectTerms(item["matchNames"]?.jsonArray, tags, tree.primaryName, tree.alternateName, categoryExclude)

        val locationSet = item["locationSet"]?.jsonObject
        val include = locationSet?.get("include")?.jsonArray
        val exclude = locationSet?.get("exclude")?.jsonArray
        val includeCountryCodes =
            if (include != null) include.parseCountryCodes() ?: return null
            else emptyList()
        val excludeCountryCodes =
            if (exclude != null) exclude.parseCountryCodes() ?: return null
            else emptyList()

        val preserveTags = item["preserveTags"]
            ?.jsonArray?.map { Regex(it.jsonPrimitive.content) }
            ?: categoryPreserveTags
            ?: emptyList()

        val addTags = tags + targetTags

        // Alternate, less-desired taggings: keep the brand's identity (its QID) but swap the
        // category for the alternate key/value, so the brand also matches elements tagged
        // that way. Skip any that are identical to the canonical matching tags.
        val alternateTags = item["matchTags"]?.jsonArray?.mapNotNull { matchTagElement ->
            val kv = matchTagElement.jsonPrimitive.content.split('/', limit = 2)
            if (kv.size != 2) return@mapNotNull null
            val alternate = mapOf(tree.mainTag to qid, kv[0] to kv[1])
            if (alternate == targetTags) null else alternate
        }?.distinct() ?: emptyList()

        return BaseFeature(
            id = "$presetId/$itemId",
            tags = targetTags,
            alternateTags = alternateTags,
            geometry = preset.geometry,
            icon = preset.icon,
            imageURL = wikidataLogos[qid],
            names = listOf(displayName),
            terms = terms,
            includeCountryCodes = includeCountryCodes,
            excludeCountryCodes = excludeCountryCodes,
            isSearchable = itemId !in dissolvedItemIds,
            matchScore = 2.0f,
            isSuggestion = true,
            addTags = addTags,
            preserveTags = preserveTags,
            // Inherit the parent's wildcard keys (e.g. `shop` from a generic `shop=*` preset) so the
            // brand matches any element carrying that key. addTags/removeTags are concrete (the item
            // supplies the actual value, e.g. shop=truck_repair), so they need no wildcard keys.
            tagKeys = preset.tagKeys,
            addTagKeys = emptySet(),
            removeTagKeys = emptySet(),
        )
    }

    companion object {

        /** Collects search terms: the item's matchNames plus the values of name-like tags.
         *  Mirrors the NSI's `collectTerms`. Name-like tag values matching the category's [exclude]
         *  patterns are skipped (generic / overly-common names) */
        private fun collectTerms(
            matchNames: JsonArray?,
            tags: Map<String, String>,
            primaryNameLikeTags: Regex,
            alternativeNameLikeTags: Regex,
            exclude: List<Regex>,
        ): List<String> {
            val terms = LinkedHashSet<String>()
            matchNames?.forEach { terms.add(it.jsonPrimitive.content) }
            for ((osmKey, value) in tags) {
                // the `name` tag is already prioritized above terms; skip non-name-like suffixes
                if (osmKey == "name") continue
                if (NOT_NAME.containsMatchIn(osmKey)) continue
                if (primaryNameLikeTags.containsMatchIn(osmKey) || alternativeNameLikeTags.containsMatchIn(osmKey)) {
                    if (exclude.any { it.containsMatchIn(value) }) continue
                    terms.add(value.lowercase())
                }
            }
            return terms.sorted()
        }

        /**
         * Picks the most specific iD preset matching the given tags. Mirrors the NSI's
         * `pickBestChildPreset`
         */
        private fun Map<String, BaseFeature>.pickBest(
            tags: Map<String, String>
        ): Pair<String, BaseFeature>? {
            if (isEmpty()) return null
            if (size == 1) return entries.first().toPair()

            // The best iD preset for an NSI entry is determined by count of tags that have
            // matched (more is better) and position for multi-value tags (e.g. cuisine)
            var best: Pair<String, BaseFeature>? = null
            var bestCount = 0
            var bestOrder = Int.MAX_VALUE
            for ((id, preset) in this) {
                val matchOrder = preset.matchOrder(tags)
                val presetTagsCount = preset.tags.size + preset.tagKeys.size

                if (matchOrder >= 0 && (
                    presetTagsCount > bestCount ||
                    (presetTagsCount == bestCount && matchOrder < bestOrder)
                )) {
                    bestCount = presetTagsCount
                    bestOrder = matchOrder
                    best = id to preset
                }
            }
            return best
        }

        /** How well this feature matches the given [tags].
         *  -1 if not, the better, the lower the number
         */
        private fun BaseFeature.matchOrder(tags: Map<String, String>): Int {
            var order = 0
            for ((key, value) in this.tags) {
                val nsiValue = tags[key] ?: return -1
                if (key in SEMICOLON_SPLITTED_KEYS) {
                    val index = nsiValue.split(';').indexOf(value)
                    if (index == -1) return -1
                    // a smaller element index yields a lower order
                    order += index
                } else if (value != nsiValue) {
                    return -1
                }
            }
            for (key in this.tagKeys) {
                if (!tags.containsKey(key)) return -1
            }
            return order
        }

        private val QID = Regex("Q[0-9]+")

        private val NOT_NAME = Regex(
            ":(colour|type|left|right|etymology|pronunciation|wikipedia|wikidata)$",
            RegexOption.IGNORE_CASE
        )

        // Tags that NSI allows to process as multi-valued
        private val SEMICOLON_SPLITTED_KEYS = setOf(
            "agrarian", "beauty", "books", "clothes", "cuisine", "electronics_repair",
            "healthcare:speciality", "gambling", "social_facility", "social_facility:for", "shoes",
            "sport", "trade", "vending", "waste",
        )

        // Exceptions where the NSI `key/value` doesn't match the iD preset path `key/value`.
        // See also https://github.com/openstreetmap/iD/issues/11527
        // id-tagging-schema occasionally moves their presets around, changing their presetIDs.
        private val PRESET_PATH_OVERRIDES = mapOf(
            "highway/bus_stop" to "public_transport/platform/bus_point",
            "amenity/ferry_terminal" to "public_transport/station_ferry",
            "amenity/college" to "education/college",
            "amenity/driving_school" to "education/driving_school",
            "amenity/dancing_school" to "education/dancing_school",
            "amenity/kindergarten" to "education/kindergarten",
            "amenity/language_school" to "education/language_school",
            "amenity/music_school" to "education/music_school",
            "amenity/prep_school" to "education/prep_school",
            "amenity/school" to "education/school",
            "amenity/university" to "education/university",
            "emergency/water_rescue" to "emergency/lifeboat_station"
        )
    }
}
