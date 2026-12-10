package de.westnordost.osmfeatures

import de.westnordost.osmfeatures.GeometryType.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NSIPresetsJsonParserTest {

    private val idPresets = useResource("nsi_id_presets_min.json") {
        IDPresetsJsonParser().parse(it)
    }.associateBy { it.id }

    private val trees = useResource("nsi_trees_min.json") { NSITreesJsonParser().parse(it) }

    private fun parse(
        file: String,
        dissolvedItemIds: Set<String> = emptySet(),
        wikidataLogos: Map<String, String> = emptyMap()
    ): List<BaseFeature> =
        useResource(file) { NSIPresetsJsonParser(idPresets, trees, dissolvedItemIds, wikidataLogos).parse(it) }

    private fun List<BaseFeature>.byId(id: String): BaseFeature = first { it.id == id }

    //region parent preset selection

    @Test
    fun does_not_pick_parent_preset_with_unmatched_tags() {
        // A generic fast_food item (no cuisine) must not be matched to a more specific parent
        // such as burger/sandwich/ice_cream, whose cuisine tag it does not have.
        val feature = parse("nsi_parent_preset.json").byId("amenity/fast_food/generic-fastfood-000001")
        assertEquals("maki-fast-food", feature.icon)
    }

    @Test
    fun picks_most_specific_parent_preset() {
        // cuisine=sandwich -> the sandwich fast food parent, not generic fast food
        val feature = parse("nsi_parent_preset.json").byId("amenity/fast_food/sandwich/sandwich-place-000002")
        assertEquals("temaki-sandwich", feature.icon)
    }

    @Test
    fun semicolon_value_matches_parent_of_first_listed_value() {
        // cuisine=sandwich;burger;ice_cream -> sandwich (the first-listed value wins)
        val feature = parse("nsi_parent_preset.json").byId("amenity/fast_food/sandwich/multi-cuisine-000003")
        assertEquals("temaki-sandwich", feature.icon)
    }

    @Test
    fun semicolon_order_matters() {
        // same values as above but cuisine=ice_cream;burger;sandwich -> now ice_cream wins
        val feature = parse("nsi_parent_preset.json").byId("amenity/fast_food/ice_cream/icecream-first-000004")
        assertEquals("temaki-ice-cream", feature.icon)
    }

    @Test
    fun falls_back_to_generic_parent_preset_inheriting_its_wildcard_tag_keys() {
        // shop/truck_repair has no specific iD preset, so it falls back to the generic `shop`
        // preset (shop=*). The brand should then match any shop (tagKeys) carrying its wikidata,
        // while the concrete shop=truck_repair is only applied via addTags.
        val feature = parse("nsi_fallback.json").byId("shop/daf-f0ee07")
        assertEquals(mapOf("brand:wikidata" to "Q27489"), feature.tags)
        assertEquals(setOf("shop"), feature.tagKeys)
        assertEquals(
            mapOf("brand" to "DAF", "brand:wikidata" to "Q27489", "name" to "DAF", "shop" to "truck_repair"),
            feature.addTags
        )
    }

    //endregion

    @Test
    fun parses_all_fields() {
        val feature = parse("nsi_all_fields.json").byId("amenity/fast_food/sandwich/arbys-3c08fb")
        assertEquals("amenity/fast_food/sandwich/arbys-3c08fb", feature.id)
        assertEquals(
            mapOf("brand:wikidata" to "Q630866", "amenity" to "fast_food", "cuisine" to "sandwich"),
            feature.tags
        )
        assertEquals(
            mapOf(
                "amenity" to "fast_food", "brand" to "Arby's", "brand:wikidata" to "Q630866",
                "cuisine" to "sandwich", "name" to "Arby's", "takeaway" to "yes"
            ),
            feature.addTags
        )
        assertEquals(feature.addTags, feature.removeTags)
        assertEquals(listOf(POINT, AREA), feature.geometry)
        assertEquals("temaki-sandwich", feature.icon)
        assertEquals("Arby's", feature.name)
        assertEquals(listOf("Arby's"), feature.names)
        assertEquals(listOf("arby's", "arbys"), feature.terms)
        assertEquals(listOf("DE", "GB"), feature.includeCountryCodes)
        assertEquals(listOf("IT"), feature.excludeCountryCodes)
        assertEquals(2.0f, feature.matchScore, 0.001f)
        assertTrue(feature.isSuggestion)
        assertTrue(feature.isSearchable)
        assertEquals(listOf("^name"), feature.preserveTags.map { it.pattern })
        assertTrue(feature.tagKeys.isEmpty())
        assertTrue(feature.addTagKeys.isEmpty())
        assertTrue(feature.removeTagKeys.isEmpty())
    }

    @Test
    fun single_parent_preset_and_category_preserveTags_and_subdivision() {
        val feature = parse("nsi_location.json").byId("shop/supermarket/aldi-3a2eb7")
        assertEquals(mapOf("brand:wikidata" to "Q41171373", "shop" to "supermarket"), feature.tags)
        assertEquals(listOf(POINT, AREA), feature.geometry)
        assertEquals("maki-grocery", feature.icon)
        // "us-ny.geojson" -> "US-NY"
        assertEquals(listOf("US-NY"), feature.includeCountryCodes)
        // item has no preserveTags, so the category's are used
        assertEquals(listOf("^operator$"), feature.preserveTags.map { it.pattern })
        assertEquals(listOf("aldi"), feature.terms)
    }

    @Test
    fun expands_m49() {
        val feature = parse("nsi_location.json").byId("public_transport/platform/bus_point/busnet-222222")
        assertEquals(mapOf("network:wikidata" to "Q12345", "highway" to "bus_stop"), feature.tags)
        assertEquals(listOf(POINT, LINE, AREA), feature.geometry)
        // "150" (Europe) is expanded to its member countries
        assertTrue(feature.includeCountryCodes.contains("DE"))
        assertTrue(feature.includeCountryCodes.contains("FR"))
        assertTrue(feature.includeCountryCodes.size > 40)
    }

    @Test
    fun applies_preset_path_override() {
        val feature = parse("nsi_location.json").byId("education/school/schoolop-333333")
        assertEquals(mapOf("operator:wikidata" to "Q23456", "amenity" to "school"), feature.tags)
        assertEquals("maki-school", feature.icon)
        assertEquals(listOf("DE"), feature.includeCountryCodes)
        assertEquals(listOf("some school operator"), feature.terms)
    }

    @Test
    fun ferry_generates_two_features() {
        val features = parse("nsi_ferry.json")
        val relation = features.byId("type/route/ferry/ferry-444444")
        val way = features.byId("route/ferry/ferry-444444")
        assertEquals(listOf(RELATION), relation.geometry)
        assertEquals(listOf(LINE), way.geometry)
        assertEquals(
            mapOf("network:wikidata" to "Q34567", "type" to "route", "route" to "ferry"),
            relation.tags
        )
        assertEquals(mapOf("network:wikidata" to "Q34567", "route" to "ferry"), way.tags)
    }

    @Test
    fun drops_invalid_and_unsupported_presets() {
        // invalid tkv, tree not in trees.json, no tags, no displayName, no parent preset,
        // no wikidata, and unsupported locationSets (custom geojson / lat-lon) are all dropped
        assertTrue(parse("nsi_dropped.json").isEmpty())
    }

    @Test
    fun dissolved_items_are_not_searchable() {
        val features = parse("nsi_all_fields.json", dissolvedItemIds = setOf("blurb-111111"))
        assertFalse(features.byId("amenity/fast_food/blurb-111111").isSearchable)
        assertTrue(features.byId("amenity/fast_food/sandwich/arbys-3c08fb").isSearchable)
    }

    @Test
    fun populates_imageURL_from_wikidata_logos() {
        val logos = useResource("nsi_wikidata.json") { NSIWikidataJsonParser().parse(it) }
        val features = parse("nsi_all_fields.json", wikidataLogos = logos)
        assertEquals(
            "https://example.com/arbys-facebook.png",
            features.byId("amenity/fast_food/sandwich/arbys-3c08fb").imageURL
        )
        // blurb's QID is not in the wikidata logos -> no image
        assertNull(features.byId("amenity/fast_food/blurb-111111").imageURL)
    }

    @Test
    fun imageURL_is_null_without_wikidata() {
        val features = parse("nsi_all_fields.json")
        assertNull(features.byId("amenity/fast_food/sandwich/arbys-3c08fb").imageURL)
    }

    @Test
    fun parses_matchTags_into_alternateTags() {
        val features = parse("nsi_alternate_tags.json")
        // same-key alternate taggings keep the brand's wikidata
        val supermarket = features.byId("shop/supermarket/supermarket-1")
        assertEquals(
            listOf(
                mapOf("brand:wikidata" to "Q111", "shop" to "convenience"),
                mapOf("brand:wikidata" to "Q111", "shop" to "department_store")
            ),
            supermarket.alternateTags
        )
        // different-key alternate tagging
        val agency = features.byId("office/government/agency-1")
        assertEquals(
            listOf(mapOf("operator:wikidata" to "Q222", "amenity" to "police")),
            agency.alternateTags
        )
        // a matchTag identical to the canonical matching tags is redundant -> dropped
        assertTrue(features.byId("shop/supermarket/redundant-1").alternateTags.isEmpty())
    }

    @Test
    fun alternateTags_empty_when_no_matchTags() {
        val features = parse("nsi_all_fields.json")
        assertTrue(features.byId("amenity/fast_food/sandwich/arbys-3c08fb").alternateTags.isEmpty())
    }

    @Test
    fun excludes_generic_and_common_name_terms() {
        val features = parse("nsi_exclude.json")
        val brand1 = features.byId("shop/supermarket/brand-1")
        // alt_name=Supermarket (generic) and operator=City Market (named) are excluded from terms,
        // but matchNames are kept (as in the NSI) and the non-excluded brand term remains
        assertEquals(listOf("city market", "some brand"), brand1.terms)
        assertEquals(listOf("Some Brand"), brand1.names)
    }

    @Test
    fun exclude_does_not_remove_displayName() {
        val features = parse("nsi_exclude.json")
        val brand2 = features.byId("shop/supermarket/brand-2")
        // displayName matches an exclude pattern but is kept (only terms are filtered)
        assertEquals(listOf("City Market"), brand2.names)
        // the brand term is excluded and there are no matchNames -> no terms
        assertTrue(brand2.terms.isEmpty())
    }

    @Test
    fun parse_real_data() = runBlocking {
        val client = HttpClient(CIO) { expectSuccess = true }

        val idPresetsJson = client
            .get("https://raw.githubusercontent.com/openstreetmap/id-tagging-schema/main/dist/presets.json")
            .bodyAsText()
        val realIdPresets = IDPresetsJsonParser().parse(idPresetsJson).associateBy { it.id }

        val treesJson = client
            .get("https://cdn.jsdelivr.net/npm/name-suggestion-index@latest/dist/json/trees.json")
            .bodyAsText()
        val realTrees = NSITreesJsonParser().parse(treesJson)

        val nsiJson = client
            .get("https://cdn.jsdelivr.net/npm/name-suggestion-index@latest/dist/json/nsi.json")
            .bodyAsText()

        val features = NSIPresetsJsonParser(realIdPresets, realTrees).parse(nsiJson)
        // should not crash etc
        assertTrue(features.size > 20000)
    }
}
