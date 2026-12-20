package gr.chrishack.backroadnav.routing

import gr.chrishack.backroadnav.model.*
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 2-pass Traffic-Aware Routing Engine:
 *   Pass 1: Compute baseline fast route + selected profile route (Backroads / Side Streets / etc.).
 *   Pass 2: Inspect live traffic (TomTom Incidents + Flow Samples + Manual Blocks + Demo Traffic),
 *           convert jammed corridor segments into GeoJSON `[lon, lat]` `exclude_polygons`,
 *           and re-query Valhalla to produce a clean bypass route with estimated time savings.
 */
class TrafficAwareRouter(
    private val valhallaClient: ValhallaClient,
    private val trafficClient: TrafficClient,
) {
    companion object {
        const val MAX_EXCLUDE_POLYGONS = 18
        const val MIN_ORIGIN_DEST_CLEARANCE_M = 250.0
        const val CORRIDOR_MATCH_DISTANCE_M = 180.0
        const val MAX_SELECTABLE_ROUTES = 5

        /**
         * Pure corridor deduplicator: removes routes whose 5 evenly spaced interior points
         * (20%, 35%, 50%, 65%, 80%) lie virtually on top of an already-kept route
         * (avg distance < 65 m AND max distance < 140 m).
         */
        fun deduplicateRoutes(
            candidates: List<NavRoute>,
            maxRoutes: Int = MAX_SELECTABLE_ROUTES,
        ): List<NavRoute> {
            val kept = mutableListOf<NavRoute>()
            val fractions = doubleArrayOf(0.20, 0.35, 0.50, 0.65, 0.80)
            for (cand in candidates) {
                if (cand.shape.size < 2) continue
                val isDuplicate = kept.any { existing ->
                    if (existing.id == cand.id) return@any true
                    val dists = fractions.map { frac ->
                        val idx = (cand.shape.lastIndex * frac).roundToInt().coerceIn(0, cand.shape.lastIndex)
                        GeoUtils.snapToPolyline(cand.shape[idx], existing.shape).second
                    }
                    dists.average() < 65.0 && (dists.maxOrNull() ?: 0.0) < 140.0
                }
                if (!isDuplicate) {
                    kept.add(cand)
                    if (kept.size >= maxRoutes) break
                }
            }
            return kept
        }
    }

    suspend fun computeRoute(
        endpoint: String,
        origin: LatLngPoint,
        destination: LatLngPoint,
        profile: RoutingProfile,
        tuning: RoutingTuning,
        language: VoiceLanguage,
        tomTomApiKey: String,
        trafficDemoMode: Boolean,
        manualBlocks: List<ManualTrafficBlock> = emptyList(),
        enableMultiStrategy: Boolean = true,
    ): RouteComparison = coroutineScope {
        // Pass 1A: Desired profile route
        val profileRoutes = valhallaClient.fetchRoutes(
            endpoint = endpoint,
            origin = origin,
            destination = destination,
            profile = profile,
            tuning = tuning,
            language = language,
            alternates = 2,
        )
        val initialRoute = profileRoutes.first()
        val extraCandidates = mutableListOf<NavRoute>()
        extraCandidates.addAll(profileRoutes.drop(1).mapIndexed { i, r ->
            r.copy(isAlternate = true, label = "${profile.shortLabelEl} #${i + 2}")
        })

        // Pass 1B: Baseline main-road route for comparison & traffic corridor scanning
        val baselineRoute = if (profile != RoutingProfile.FASTEST) {
            runCatching {
                valhallaClient.fetchRoutes(
                    endpoint = endpoint,
                    origin = origin,
                    destination = destination,
                    profile = RoutingProfile.FASTEST,
                    tuning = tuning,
                    language = language,
                    alternates = 0,
                    ignoreUserTuning = true,
                ).firstOrNull()?.copy(isAlternate = true, label = "Γρήγορη (Κύριος Δρόμος)")
            }.getOrNull() ?: initialRoute
        } else {
            initialRoute
        }

        // Pass 1C: Parallel multi-strategy discovery (3–5 genuinely distinct routes!)
        if (enableMultiStrategy) {
            data class StrategySpec(
                val p: RoutingProfile,
                val shortest: Boolean,
                val label: String,
                val tuningOverride: RoutingTuning = tuning,
            )

            val specs = when (profile) {
                RoutingProfile.SIDE_STREETS -> listOf(
                    StrategySpec(
                        RoutingProfile.SIDE_STREETS,
                        shortest = true,
                        label = "Στενά (Σύντομη)",
                        tuningOverride = tuning.copy(highwayAvoidance = 1f, sideStreetPreference = 1f),
                    ),
                    StrategySpec(RoutingProfile.BACKROADS, shortest = false, label = "Επαρχιακοί"),
                )
                RoutingProfile.BACKROADS, RoutingProfile.MOTO_TWISTY -> listOf(
                    StrategySpec(RoutingProfile.SIDE_STREETS, shortest = true, label = "Στενά / Bypass"),
                    StrategySpec(RoutingProfile.NO_TOLLS, shortest = false, label = "Χωρίς Διόδια"),
                )
                RoutingProfile.FASTEST, RoutingProfile.NO_TOLLS -> listOf(
                    StrategySpec(RoutingProfile.BACKROADS, shortest = false, label = "Επαρχιακοί"),
                    StrategySpec(RoutingProfile.SIDE_STREETS, shortest = false, label = "Στενά / Bypass"),
                )
            }

            val parallelResults = specs.map { spec ->
                async {
                    runCatching {
                        valhallaClient.fetchRoutes(
                            endpoint = endpoint,
                            origin = origin,
                            destination = destination,
                            profile = spec.p,
                            tuning = spec.tuningOverride,
                            language = language,
                            alternates = 1,
                            shortest = spec.shortest,
                        ).mapIndexed { idx, r ->
                            r.copy(
                                isAlternate = true,
                                label = if (idx == 0) spec.label else "${spec.label} #${idx + 1}",
                            )
                        }
                    }.getOrDefault(emptyList())
                }
            }.awaitAll().flatten()

            extraCandidates.addAll(parallelResults)

            // Guarantee extra corridor on backroad/side-street trips > 2.5 km via mid-route detour probe
            val preliminaryUnique = deduplicateRoutes(listOf(initialRoute) + extraCandidates)
            if (preliminaryUnique.size < 3 && initialRoute.totalLengthKm > 2.5 && initialRoute.shape.size >= 6) {
                val midPt = initialRoute.shape[initialRoute.shape.size / 2]
                if (GeoUtils.isSafeToExclude(midPt, origin, destination, 400.0)) {
                    val detourPoly = listOf(GeoUtils.createAvoidPolygon(midPt, 160.0, sides = 8))
                    val detourRoutes = runCatching {
                        valhallaClient.fetchRoutes(
                            endpoint = endpoint,
                            origin = origin,
                            destination = destination,
                            profile = profile,
                            tuning = tuning,
                            language = language,
                            excludePolygons = detourPoly,
                            alternates = 0,
                        ).map { it.copy(isAlternate = true, label = "${profile.shortLabelEl} (Άλλος Άξονας)") }
                    }.getOrDefault(emptyList())
                    extraCandidates.addAll(detourRoutes)
                }
            }
        }

        val initialAlternates = extraCandidates

        // Gather traffic data (Live TomTom / Demo Simulator / Manual long-press blocks)
        val hasKey = tomTomApiKey.isNotBlank()
        val scanBbox = GeoUtils.boundingBoxOf(
            baselineRoute.shape + initialRoute.shape,
            paddingMeters = 800.0,
        )

        val incidents = mutableListOf<TrafficIncident>()
        val flowSamples = mutableListOf<TrafficFlowSample>()
        var isSimulated = false
        var tomTomSummary: TomTomRouteTrafficSummary? = null

        val sourceLabel = when {
            hasKey -> {
                incidents.addAll(trafficClient.fetchIncidents(scanBbox, tomTomApiKey, language.code))
                flowSamples.addAll(trafficClient.sampleFlowAlongRoute(initialRoute.shape, tomTomApiKey, maxSamples = 6))
                tomTomSummary = trafficClient.fetchRouteTrafficSummary(origin, destination, tomTomApiKey)
                "TomTom Live"
            }
            trafficDemoMode -> {
                val (simIncidents, simFlows) = SimulatedTrafficGenerator.generateAlongRoute(initialRoute.shape)
                incidents.addAll(simIncidents)
                flowSamples.addAll(simFlows)
                isSimulated = true
                "Demo Κίνησης"
            }
            else -> {
                if (manualBlocks.isNotEmpty()) "Χειροκίνητα Μπλοκαρίσματα" else "Χωρίς Live Key"
            }
        }

        // Build congested segments & avoidance polygons
        val thresholdRatio = tuning.effectiveTrafficThreshold(profile)
        val congestedSegments = mutableListOf<CongestedSegment>()
        val avoidanceCenters = mutableListOf<Pair<LatLngPoint, Double>>() // (center, radiusMeters)

        // Manual blocks always take top priority
        for (block in manualBlocks) {
            avoidanceCenters.add(block.center to block.radiusMeters)
            congestedSegments.add(
                CongestedSegment(
                    coordinates = listOf(block.center),
                    severity = 4,
                    delaySeconds = 360,
                    description = block.label,
                )
            )
        }

        // Incidents affecting or close to initialRoute (severity >= 2 or closure)
        val relevantIncidents = incidents.filter { inc ->
            inc.isClosure || inc.severity >= 2
        }.sortedByDescending { it.severity * 1000 + it.delaySeconds }

        for (inc in relevantIncidents) {
            val mid = inc.midpoint()
            val (_, distToRoute, _) = GeoUtils.snapToPolyline(mid, initialRoute.shape)
            val affectsActiveRoute = distToRoute <= CORRIDOR_MATCH_DISTANCE_M

            if (inc.coordinates.size >= 2) {
                congestedSegments.add(
                    CongestedSegment(
                        coordinates = inc.coordinates,
                        severity = inc.severity,
                        delaySeconds = inc.delaySeconds,
                        description = inc.description,
                    )
                )
            }
            if (affectsActiveRoute) {
                // Sample up to 3 points along long incidents so the router steers fully around them
                val incPts = when {
                    inc.coordinates.size <= 3 -> listOf(mid)
                    else -> listOf(
                        inc.coordinates[inc.coordinates.size / 4],
                        mid,
                        inc.coordinates[(inc.coordinates.size * 3) / 4],
                    )
                }
                val radius = if (inc.isClosure) 120.0 else 95.0
                for (pt in incPts) {
                    avoidanceCenters.add(pt to radius)
                }
            }
        }

        // Slow flow samples along active route
        for (sample in flowSamples) {
            if (sample.isCongested(thresholdRatio)) {
                val severity = when {
                    sample.roadClosure -> 4
                    sample.speedRatio < 0.35 -> 3
                    else -> 2
                }
                val segCoords = extractLocalSegment(initialRoute.shape, sample.point, radiusMeters = 180.0)
                if (segCoords.size >= 2) {
                    congestedSegments.add(
                        CongestedSegment(
                            coordinates = segCoords,
                            severity = severity,
                            delaySeconds = ((1.0 - sample.speedRatio) * 180.0).roundToInt().coerceAtLeast(30),
                            description = "Αργή ροή: ${sample.currentSpeedKmh.roundToInt()}/${sample.freeFlowSpeedKmh.roundToInt()} km/h",
                            speedRatio = sample.speedRatio,
                        )
                    )
                }
                avoidanceCenters.add(sample.point to 90.0)
            }
        }

        // Filter out polygons too close to origin or destination and deduplicate overlapping centers
        val filteredPolygons = buildAvoidancePolygons(
            centers = avoidanceCenters,
            origin = origin,
            destination = destination,
        )

        val estimatedDelaySec = computeTotalDelaySeconds(
            incidents = relevantIncidents,
            initialRoute = initialRoute,
            tomTomSummary = tomTomSummary,
            manualBlockCount = manualBlocks.size,
            congestedFlowCount = flowSamples.count { it.isCongested(thresholdRatio) },
        )

        // Pass 2: If congestion or manual blocks exist on route, re-route around them!
        val shouldBypass = filteredPolygons.isNotEmpty()
        var activeRoute = initialRoute.copy(trafficDelaySec = estimatedDelaySec.toDouble())
        var bypassAlternates: List<NavRoute> = initialAlternates
        var savedSeconds = 0

        if (shouldBypass) {
            val bypassCandidates = runCatching {
                valhallaClient.fetchRoutes(
                    endpoint = endpoint,
                    origin = origin,
                    destination = destination,
                    profile = profile,
                    tuning = tuning,
                    language = language,
                    excludePolygons = filteredPolygons,
                    alternates = 1,
                    isBypass = true,
                )
            }.getOrNull().orEmpty()

            val bestBypass = bypassCandidates.firstOrNull()
            if (bestBypass != null) {
                val oldEffectiveSec = initialRoute.baseDurationSec + estimatedDelaySec
                val newEffectiveSec = bestBypass.baseDurationSec
                savedSeconds = max(0, (oldEffectiveSec - newEffectiveSec).roundToInt())

                // Use the bypass route if user has manual blocks, closures, demo mode, or it actually saves/is reasonable
                val routeChanged = !shapesAreVirtuallyIdentical(initialRoute.shape, bestBypass.shape)
                val reasonableDetour = newEffectiveSec <= oldEffectiveSec + 180.0
                if (manualBlocks.isNotEmpty() || isSimulated || (routeChanged && reasonableDetour)) {
                    activeRoute = bestBypass.copy(
                        trafficDelaySec = 0.0,
                        isBypass = routeChanged,
                        label = if (routeChanged) "${profile.shortLabelEl} (Παράκαμψη)" else profile.labelEl,
                    )
                    bypassAlternates = listOf(initialRoute.copy(isAlternate = true, trafficDelaySec = estimatedDelaySec.toDouble())) +
                        bypassCandidates.drop(1)
                }
            }
        }

        val analysis = TrafficAnalysis(
            congestedSegments = congestedSegments,
            incidents = incidents,
            flowSamples = flowSamples,
            avoidancePolygons = filteredPolygons,
            totalDelaySeconds = estimatedDelaySec,
            estimatedSavedSeconds = savedSeconds,
            isSimulated = isSimulated,
            sourceLabel = sourceLabel,
        )

        val combinedAlternates = deduplicateRoutes(
            listOf(activeRoute) + bypassAlternates + listOfNotNull(baselineRoute.takeIf { it.id != activeRoute.id }),
            maxRoutes = MAX_SELECTABLE_ROUTES,
        ).filter { it.id != activeRoute.id }

        return@coroutineScope RouteComparison(
            activeRoute = activeRoute,
            baselineMainRoute = if (activeRoute.id != baselineRoute.id && combinedAlternates.none { it.id == baselineRoute.id }) baselineRoute else null,
            alternates = combinedAlternates,
            trafficAnalysis = analysis,
            manualBlocks = manualBlocks,
        )
    }

    internal fun buildAvoidancePolygons(
        centers: List<Pair<LatLngPoint, Double>>,
        origin: LatLngPoint,
        destination: LatLngPoint,
    ): List<List<List<Double>>> {
        val keptCenters = mutableListOf<Pair<LatLngPoint, Double>>()
        for ((pt, radius) in centers) {
            if (!GeoUtils.isSafeToExclude(pt, origin, destination, MIN_ORIGIN_DEST_CLEARANCE_M)) {
                continue
            }
            val overlapsExisting = keptCenters.any { (existingPt, existingR) ->
                GeoUtils.haversineMeters(pt, existingPt) < max(radius, existingR) * 0.9
            }
            if (!overlapsExisting) {
                keptCenters.add(pt to radius)
            }
            if (keptCenters.size >= MAX_EXCLUDE_POLYGONS) break
        }
        return keptCenters.map { (pt, r) ->
            GeoUtils.createAvoidPolygon(pt, r, sides = 8)
        }
    }

    private fun computeTotalDelaySeconds(
        incidents: List<TrafficIncident>,
        initialRoute: NavRoute,
        tomTomSummary: TomTomRouteTrafficSummary?,
        manualBlockCount: Int,
        congestedFlowCount: Int,
    ): Int {
        if (tomTomSummary != null && tomTomSummary.trafficDelaySeconds > 0) {
            return tomTomSummary.trafficDelaySeconds
        }
        val onRouteIncidentsDelay = incidents
            .filter { inc ->
                val (_, dist, _) = GeoUtils.snapToPolyline(inc.midpoint(), initialRoute.shape)
                dist <= CORRIDOR_MATCH_DISTANCE_M
            }
            .sumOf { it.delaySeconds }
        if (onRouteIncidentsDelay > 0) return onRouteIncidentsDelay
        return (manualBlockCount * 300) + (congestedFlowCount * 90)
    }

    private fun extractLocalSegment(
        shape: List<LatLngPoint>,
        center: LatLngPoint,
        radiusMeters: Double,
    ): List<LatLngPoint> {
        if (shape.size < 2) return shape
        val (segIdx, _, _) = GeoUtils.snapToPolyline(center, shape)
        var start = segIdx
        var end = (segIdx + 1).coerceAtMost(shape.lastIndex)
        while (start > 0 && GeoUtils.haversineMeters(shape[start], center) < radiusMeters) {
            start--
        }
        while (end < shape.lastIndex && GeoUtils.haversineMeters(shape[end], center) < radiusMeters) {
            end++
        }
        return shape.subList(start, end + 1)
    }

    private fun shapesAreVirtuallyIdentical(a: List<LatLngPoint>, b: List<LatLngPoint>): Boolean {
        if (a.isEmpty() || b.isEmpty()) return a.isEmpty() && b.isEmpty()
        val midA = a[a.size / 2]
        val (_, dist, _) = GeoUtils.snapToPolyline(midA, b)
        return dist < 35.0
    }
}
