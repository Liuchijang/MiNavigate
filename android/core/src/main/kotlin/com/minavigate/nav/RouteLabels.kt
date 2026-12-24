package com.minavigate.nav

/** What tells the offered routes apart, one short label each, in the order given. */
object RouteLabels {
    fun of(routes: List<Route>): List<String> {
        val fastest = routes.minOfOrNull { it.durationS ?: Double.MAX_VALUE }
        val shortest = routes.minOfOrNull { it.lengthM }
        val fewest = routes.minOfOrNull { it.maneuvers.size }
        var named = false
        return routes.map { r ->
            when {
                // Only one of several equally fast routes gets the name.
                !named && r.durationS != null && r.durationS == fastest -> "Fastest".also { named = true }
                r.lengthM == shortest -> "Shortest"
                r.maneuvers.size == fewest -> "Fewest turns"
                else -> "Alternative"
            }
        }
    }
}

/** The street most of the way runs along; null when no street has a name. */
fun Route.mainStreet(): String? {
    val metres = HashMap<String, Double>()
    streets.forEachIndexed { i, s -> if (s.isNotEmpty()) metres.merge(s, cumulativeM[i + 1] - cumulativeM[i], Double::plus) }
    return metres.maxByOrNull { it.value }?.key
}
