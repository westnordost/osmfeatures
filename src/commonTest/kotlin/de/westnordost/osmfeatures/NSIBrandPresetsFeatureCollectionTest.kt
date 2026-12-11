package de.westnordost.osmfeatures

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NSIBrandPresetsFeatureCollectionTest {

    private val idPresets = useResource("nsi_id_presets_min.json") {
        IDPresetsJsonParser().parse(it)
    }.associateBy { it.id }

    @Test
    fun load_brands() {
        val c = NSIBrandPresetsFeatureCollection(object : ResourceAccessAdapter {
            override fun exists(name: String) = name == "nsi.json" || name == "trees.json"
            override fun open(name: String) = when (name) {
                "nsi.json" -> resource("nsi_min.json")
                "trees.json" -> resource("nsi_trees_min.json")
                else -> throw Exception("File not found")
            }
        }, idPresets)
        val all = c.getAll(listOf(null))
        // getAll returns every feature in nsi.json (country filtering is the dictionary's job,
        // not the collection's), including the country-specific and ferry entries.
        assertEquals(7, all.size)
        assertEquals(
            setOf("Arby's", "Aldi", "Dissolved Brand", "Some Bus Network", "Some School Operator", "Some Ferry"),
            all.map { it.name }.toSet()
        )
        assertEquals("Aldi", c.get("shop/supermarket/aldi-3a2eb7", listOf(null))?.name)
        assertEquals(true, c.get("shop/supermarket/aldi-3a2eb7", listOf(null))?.isSuggestion)
    }

    @Test
    fun load_brands_by_country() {
        val c = NSIBrandPresetsFeatureCollection(object : ResourceAccessAdapter {
            override fun exists(name: String) = name == "nsi-DE.json" || name == "trees.json"
            override fun open(name: String) = when (name) {
                "nsi-DE.json" -> resource("nsi_min2.json")
                "trees.json" -> resource("nsi_trees_min.json")
                else -> throw Exception("File not found")
            }
        }, idPresets)
        assertEquals(
            setOf("Ditsch"),
            c.getAll(listOf("DE")).map { it.name }.toSet()
        )
        assertEquals("Ditsch", c.get("shop/bakery/ditsch-777777", listOf("DE"))?.name)
        assertEquals(true, c.get("shop/bakery/ditsch-777777", listOf("DE"))?.isSuggestion)
    }

    @Test
    fun dissolved_brands_are_not_searchable() {
        val c = NSIBrandPresetsFeatureCollection(object : ResourceAccessAdapter {
            override fun exists(name: String) =
                name == "nsi.json" || name == "dissolved.json" || name == "trees.json"
            override fun open(name: String) = when (name) {
                "nsi.json" -> resource("nsi_min.json")
                "dissolved.json" -> resource("nsi_dissolved.json")
                "trees.json" -> resource("nsi_trees_min.json")
                else -> throw Exception("File not found")
            }
        }, idPresets)
        assertEquals(false, c.get("amenity/fast_food/blurb-111111", listOf(null))?.isSearchable)
        assertEquals(true, c.get("shop/supermarket/aldi-3a2eb7", listOf(null))?.isSearchable)
    }

    @Test
    fun loads_brand_logos_from_wikidata() {
        val c = NSIBrandPresetsFeatureCollection(object : ResourceAccessAdapter {
            override fun exists(name: String) =
                name == "nsi.json" || name == "trees.json" || name == "wikidata.json"
            override fun open(name: String) = when (name) {
                "nsi.json" -> resource("nsi_min.json")
                "trees.json" -> resource("nsi_trees_min.json")
                "wikidata.json" -> resource("nsi_wikidata.json")
                else -> throw Exception("File not found")
            }
        }, idPresets)
        assertEquals(
            "https://example.com/arbys-facebook.png",
            c.get("amenity/fast_food/sandwich/arbys-3c08fb", listOf(null))?.imageURL
        )
        // Aldi's QID is not in the wikidata logos -> no image
        assertNull(c.get("shop/supermarket/aldi-3a2eb7", listOf(null))?.imageURL)
    }
}
