package de.westnordost.osmfeatures

/** Non-localized feature collection sourcing from the name suggestion index (NSI) defined in JSON.
 *
 * The base path is defined via the given ResourceAccessAdapter. In the base path, it is expected
 * that there is a `nsi.json`, a `trees.json` and optionally a `dissolved.json` to mark dissolved
 * businesses correctly as not searchable and a `wikidata.json` to supply brand logo image URLs.
 *
 * Additionally, it is possible to place more files like e.g. `nsi-DE.json`, `nsi-US-NY.json` into
 * the directory which will be loaded lazily on demand.
 */
internal class NSIBrandPresetsFeatureCollection(
    private val fileAccess: ResourceAccessAdapter,
    private val idPresets: Map<String, BaseFeature>
) : PerCountryFeatureCollection {
    // countryCode -> lazy { featureId -> Feature }
    private val featuresByIdByCountryCode = LinkedHashMap<String?, Lazy<LinkedHashMap<String, Feature>>>(320)

    private val dissolvedItemIds: Set<String> by lazy { loadDissolvedItemIds() }

    private val trees: Map<String, NsiTree> by lazy { loadTrees() }

    private val wikidataLogos: Map<String, String> by lazy { loadWikidataLogos() }

    init {
        getOrLoadPerCountryFeatures(null)
    }

    override fun getAll(countryCodes: List<String?>): Collection<Feature> {
        val result = HashMap<String, Feature>()
        for (cc in countryCodes) {
            result.putAll(getOrLoadPerCountryFeatures(cc))
        }
        return result.values
    }

    override fun get(id: String, countryCodes: List<String?>): Feature? {
        for (countryCode in countryCodes) {
            val result = getOrLoadPerCountryFeatures(countryCode)[id]
            if (result != null) return result
        }
        return null
    }

    private fun getOrLoadPerCountryFeatures(countryCode: String?): LinkedHashMap<String, Feature> =
        featuresByIdByCountryCode.getOrPut(countryCode) {
            lazy { loadFeatures(countryCode).associateByTo(LinkedHashMap()) { it.id } }
        }.value

    private fun loadFeatures(countryCode: String?): List<BaseFeature> {
        val filename = getNsiFileName(countryCode)
        if (!fileAccess.exists(filename)) return emptyList()
        return fileAccess.open(filename).use { source ->
            NSIPresetsJsonParser(idPresets, trees, dissolvedItemIds, wikidataLogos).parse(source)
        }
    }

    private fun loadTrees(): Map<String, NsiTree> =
        fileAccess.open(TREES_FILE).use { source ->
            NSITreesJsonParser().parse(source)
        }

    private fun loadDissolvedItemIds(): Set<String> {
        if (!fileAccess.exists(DISSOLVED_FILE)) return emptySet()
        return fileAccess.open(DISSOLVED_FILE).use { source ->
            NSIDissolvedJsonParser().parse(source)
        }
    }

    private fun loadWikidataLogos(): Map<String, String> {
        if (!fileAccess.exists(WIKIDATA_FILE)) return emptyMap()
        return fileAccess.open(WIKIDATA_FILE).use { source ->
            NSIWikidataJsonParser().parse(source)
        }
    }

    private fun getNsiFileName(countryCode: String?): String =
        if (countryCode == null) "nsi.json" else "nsi-$countryCode.json"

    companion object {
        private const val TREES_FILE = "trees.json"
        private const val DISSOLVED_FILE = "dissolved.json"
        private const val WIKIDATA_FILE = "wikidata.json"
    }
}
