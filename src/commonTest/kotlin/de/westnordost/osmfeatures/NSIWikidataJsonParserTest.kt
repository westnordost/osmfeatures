package de.westnordost.osmfeatures

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NSIWikidataJsonParserTest {

    private val logos = useResource("nsi_wikidata.json") { NSIWikidataJsonParser().parse(it) }

    @Test
    fun prefers_wikidata_logo() {
        assertEquals("https://example.com/mcdonalds-commons.svg", logos["Q38076"])
    }

    @Test
    fun skips_qids_without_logos() {
        assertNull(logos["Q123456"])
        assertNull(logos["Q999999"])
    }
}
