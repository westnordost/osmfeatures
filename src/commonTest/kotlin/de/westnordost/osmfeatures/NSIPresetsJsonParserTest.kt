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

    // TODO: in general, keep the to-be-parsed NSI presets not in one big file, but separate them by test or groups of related tests

    private val idPresets = useResource("nsi_id_presets_min.json") {
        IDPresetsJsonParser().parse(it)
    }.associateBy { it.id }

    private val trees = useResource("nsi_trees_min.json") { NSITreesJsonParser().parse(it) }

    private fun parse(dissolvedItemIds: Set<String> = emptySet()): List<BaseFeature> =
        useResource("nsi_min.json") { NSIPresetsJsonParser(idPresets, trees, dissolvedItemIds).parse(it) }

    private fun List<BaseFeature>.byId(id: String): BaseFeature = first { it.id == id }


    @Test
    fun load_features_only() {
        // TODO 1: separate out into an own test testing for nsi presets that are dropped - i.e. invalid tkv, not-mentioned-in-tree, no tags, no display name, no parent preset
        // TODO 3: have one test that checks whether all fields are parsed correctly, e.g. Arby's
        // Arby's, Dissolved Brand, Aldi, bus network, school operator and 2x ferry.
        // "No Wikidata" is skipped, the two unsupported locationSets are dropped.
        assertEquals(7, parse().size)
    }

    @Test
    fun matches_most_specific_parent_preset() {
        // TODO 2 there are three cases that should be tested here, actually
        //   1. doesn't pick as parent a preset that has too many tags, i.e. one that doesn't match. For example, a NSI preset for generic fast_food should not match a preset with burger fast_food
        //   2. but the more specific the better. E.g. pick sandwich fast food as parent for Arby's rather than generic fast food (that is what is already tested here)
        //   3. finally, test the thing with the semicolons (see matchOrder). E.g. a NSI preset with cuisine=sandwich;burger;ice_cream should also have sandwich fast food as its parent. Add another test that also tests that the order matters, e.g. an NSI preset for ice_cream would rather match a pure ice cream parent preset than a cuisine=sandwich;burger;ice_cream
        val feature = parse().byId("amenity/fast_food/sandwich/arbys-3c08fb")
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
        // TODO 4 at this point, I don't think it is necessary to check all tags, we only test whether the correct parent is selected, after all. See TODO 3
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
    }

    @Test
    fun single_parent_preset_and_category_preserveTags_and_subdivision() {
        val feature = parse().byId("shop/supermarket/aldi-3a2eb7")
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
        val feature = parse().byId("public_transport/platform/bus_point/busnet-222222")
        assertEquals(mapOf("network:wikidata" to "Q12345", "highway" to "bus_stop"), feature.tags)
        assertEquals(listOf(POINT, LINE, AREA), feature.geometry)
        assertNull(feature.icon)
        // "150" (Europe) is expanded to its member countries
        assertTrue(feature.includeCountryCodes.contains("DE"))
        assertTrue(feature.includeCountryCodes.contains("FR"))
        assertTrue(feature.includeCountryCodes.size > 40)
    }

    @Test
    fun applies_preset_path_override() {
        val feature = parse().byId("education/school/schoolop-333333")
        assertEquals(mapOf("operator:wikidata" to "Q23456", "amenity" to "school"), feature.tags)
        assertEquals("maki-school", feature.icon)
        assertEquals(listOf("DE"), feature.includeCountryCodes)
        assertEquals(listOf("some school operator"), feature.terms)
    }

    @Test
    fun ferry_generates_two_features() {
        val features = parse()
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
    fun skips_items_without_wikidata() {
        assertTrue(parse().none { it.id.contains("nowikidata") })
    }

    @Test
    fun drops_unsupported_location_sets() {
        val features = parse()
        assertTrue(features.none { it.id.contains("badloc") })
        assertTrue(features.none { it.id.contains("latlon") })
    }

    @Test
    fun dissolved_items_are_not_searchable() {
        val features = parse(dissolvedItemIds = setOf("blurb-111111"))
        assertFalse(features.byId("amenity/fast_food/blurb-111111").isSearchable)
        assertTrue(features.byId("amenity/fast_food/sandwich/arbys-3c08fb").isSearchable)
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
