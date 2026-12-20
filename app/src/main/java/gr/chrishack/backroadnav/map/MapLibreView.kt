package gr.chrishack.backroadnav.map

import android.graphics.Color
import android.os.Bundle
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import gr.chrishack.backroadnav.model.*
import gr.chrishack.backroadnav.navigation.LocationFix
import gr.chrishack.backroadnav.rally.RallyStagePlan
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.*
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon

private const val SRC_TOMTOM_TRAFFIC = "src_tomtom_traffic"
private const val SRC_BASELINE_ROUTE = "src_baseline_route"
private const val SRC_ALT_ROUTES = "src_alt_routes"
private const val SRC_ACTIVE_ROUTE = "src_active_route"
private const val SRC_CONGESTION = "src_congestion"
private const val SRC_AVOID_ZONES = "src_avoid_zones"
private const val SRC_ROAD_FEATURES = "src_road_features"
private const val SRC_RALLY_CORNERS = "src_rally_corners"
private const val SRC_DEST_PIN = "src_dest_pin"
private const val SRC_USER_PUCK = "src_user_puck"

private const val LYR_TOMTOM_TRAFFIC = "lyr_tomtom_traffic"
private const val LYR_BASELINE_CASING = "lyr_baseline_casing"
private const val LYR_BASELINE_ROUTE = "lyr_baseline_route"
private const val LYR_ALT_ROUTES = "lyr_alt_routes"
private const val LYR_ACTIVE_CASING = "lyr_active_casing"
private const val LYR_ACTIVE_ROUTE = "lyr_active_route"
private const val LYR_CONGESTION_LINE = "lyr_congestion_line"
private const val LYR_CONGESTION_PT = "lyr_congestion_pt"
private const val LYR_AVOID_FILL = "lyr_avoid_fill"
private const val LYR_AVOID_BORDER = "lyr_avoid_border"
private const val LYR_ROAD_FEATURES = "lyr_road_features"
private const val LYR_RALLY_CORNERS = "lyr_rally_corners"
private const val LYR_DEST_PIN = "lyr_dest_pin"
private const val LYR_USER_PUCK = "lyr_user_puck"

/**
 * Full-screen MapLibre Native OpenGL ES map wrapped cleanly in Jetpack Compose.
 * Renders OpenFreeMap vector tiles, TomTom Live Traffic Flow raster tiles,
 * custom backroad/side-street routes, congested overlays, road furniture icons,
 * avoidance zones, and 3D turn-by-turn navigation camera follow.
 */
@Composable
fun MapLibreView(
    mapTheme: MapThemeStyle,
    tomTomApiKey: String,
    layers: LayerVisibility,
    routeComparison: RouteComparison?,
    roadFeatures: List<RoadFeature>,
    rallyStagePlan: RallyStagePlan?,
    rallyModeEnabled: Boolean,
    freeDriveHorizonRoute: NavRoute? = null,
    destinationPoint: LatLngPoint?,
    userLocation: LocationFix?,
    isNavigating: Boolean,
    followUser: Boolean,
    cameraRequestToken: Int,
    fitBoundsRequestToken: Int,
    onCameraBoundsIdle: (BoundingBox) -> Unit,
    onUserManualPan: () -> Unit,
    onLongPress: (LatLngPoint) -> Unit,
    onSelectRoute: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val mapView = remember {
        MapView(context).apply {
            onCreate(Bundle())
        }
    }

    var mapRef by remember { mutableStateOf<MapLibreMap?>(null) }
    var styleReady by remember { mutableStateOf(false) }
    var loadedStyleUrl by remember { mutableStateOf("") }

    // Keep latest callbacks without tearing down listeners
    val latestOnBounds by rememberUpdatedState(onCameraBoundsIdle)
    val latestOnPan by rememberUpdatedState(onUserManualPan)
    val latestOnLongPress by rememberUpdatedState(onLongPress)
    val latestOnSelectRoute by rememberUpdatedState(onSelectRoute)
    val latestRouteComparison by rememberUpdatedState(routeComparison)
    val latestFollowUser by rememberUpdatedState(followUser)
    val latestIsNavigating by rememberUpdatedState(isNavigating)

    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> mapView.onDestroy()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Load / switch OpenFreeMap vector style and rebuild all managed layers cleanly
    LaunchedEffect(mapRef, mapTheme.styleUrl) {
        val map = mapRef ?: return@LaunchedEffect
        if (loadedStyleUrl == mapTheme.styleUrl) return@LaunchedEffect
        styleReady = false
        loadedStyleUrl = mapTheme.styleUrl
        map.setStyle(Style.Builder().fromUri(mapTheme.styleUrl)) { style ->
            setupManagedLayers(style)
            styleReady = true
            map.projection.visibleRegion.latLngBounds.let { b ->
                latestOnBounds(BoundingBox(b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast))
            }
        }
    }

    // Update TomTom Live Traffic Flow raster layer
    LaunchedEffect(mapRef, styleReady, tomTomApiKey, layers.liveTraffic) {
        val style = mapRef?.style ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        val existingLayer = style.getLayer(LYR_TOMTOM_TRAFFIC)
        val existingSource = style.getSource(SRC_TOMTOM_TRAFFIC)
        if (existingLayer != null) style.removeLayer(existingLayer)
        if (existingSource != null) style.removeSource(existingSource)

        val key = tomTomApiKey.trim()
        if (layers.liveTraffic && key.isNotEmpty()) {
            val url = "https://api.tomtom.com/traffic/map/4/tile/flow/relative0/{z}/{x}/{y}.png?key=$key"
            val tileSet = TileSet("tileset", url).apply {
                minZoom = 6f
                maxZoom = 20f
            }
            style.addSource(RasterSource(SRC_TOMTOM_TRAFFIC, tileSet, 256))
            val rasterLayer = RasterLayer(LYR_TOMTOM_TRAFFIC, SRC_TOMTOM_TRAFFIC).apply {
                setProperties(PropertyFactory.rasterOpacity(0.85f))
            }
            if (style.getLayer(LYR_BASELINE_CASING) != null) {
                style.addLayerBelow(rasterLayer, LYR_BASELINE_CASING)
            } else {
                style.addLayer(rasterLayer)
            }
        }
    }

    // Update Route, Baseline, Alternates, Free-Drive Horizon, Congestion & Manual Avoidance Zones
    LaunchedEffect(mapRef, styleReady, routeComparison, freeDriveHorizonRoute) {
        val style = mapRef?.style ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect

        // Baseline main road (muted grey)
        val baselinePts = routeComparison?.baselineMainRoute?.shape.orEmpty()
        style.getSourceAs<GeoJsonSource>(SRC_BASELINE_ROUTE)?.setGeoJson(
            if (baselinePts.size >= 2) {
                FeatureCollection.fromFeature(Feature.fromGeometry(LineString.fromLngLats(baselinePts.map { Point.fromLngLat(it.lon, it.lat) })))
            } else FeatureCollection.fromFeatures(emptyArray())
        )

        // Alternates (clickable candidate routes rendered distinctly on map)
        val altFeatures = routeComparison?.alternates.orEmpty().mapNotNull { alt ->
            if (alt.shape.size >= 2) {
                Feature.fromGeometry(LineString.fromLngLats(alt.shape.map { Point.fromLngLat(it.lon, it.lat) }))
            } else null
        }
        style.getSourceAs<GeoJsonSource>(SRC_ALT_ROUTES)?.setGeoJson(FeatureCollection.fromFeatures(altFeatures))

        // Active route OR Free-Drive Rally Electronic Horizon (vivid amber when no destination)
        val horizon = freeDriveHorizonRoute
        val active = routeComparison?.activeRoute
        val displayedRoute = if (horizon != null && active == null) horizon else active
        val activeColorHex = if (horizon != null && active == null) {
            "#F59E0B"
        } else {
            displayedRoute?.profile?.routeColorHex ?: "#38BDF8"
        }
        style.getLayerAs<LineLayer>(LYR_ACTIVE_ROUTE)?.setProperties(
            PropertyFactory.lineColor(Color.parseColor(activeColorHex))
        )
        style.getSourceAs<GeoJsonSource>(SRC_ACTIVE_ROUTE)?.setGeoJson(
            if (displayedRoute != null && displayedRoute.shape.size >= 2) {
                FeatureCollection.fromFeature(Feature.fromGeometry(LineString.fromLngLats(displayedRoute.shape.map { Point.fromLngLat(it.lon, it.lat) })))
            } else FeatureCollection.fromFeatures(emptyArray())
        )

        // Congested segments (lines + point incidents)
        val congFeatures = routeComparison?.trafficAnalysis?.congestedSegments.orEmpty().mapNotNull { seg ->
            if (seg.coordinates.size >= 2) {
                Feature.fromGeometry(LineString.fromLngLats(seg.coordinates.map { Point.fromLngLat(it.lon, it.lat) })).apply {
                    addNumberProperty("severity", seg.severity)
                }
            } else if (seg.coordinates.size == 1) {
                val p = seg.coordinates[0]
                Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)).apply {
                    addNumberProperty("severity", seg.severity)
                }
            } else null
        }
        style.getSourceAs<GeoJsonSource>(SRC_CONGESTION)?.setGeoJson(FeatureCollection.fromFeatures(congFeatures))

        // Manual / detected avoidance zone polygons
        val polyFeatures = routeComparison?.trafficAnalysis?.avoidancePolygons.orEmpty().mapNotNull { ring ->
            if (ring.size >= 4) {
                val pts = ring.map { Point.fromLngLat(it[0], it[1]) }
                Feature.fromGeometry(Polygon.fromLngLats(listOf(pts)))
            } else null
        }
        style.getSourceAs<GeoJsonSource>(SRC_AVOID_ZONES)?.setGeoJson(FeatureCollection.fromFeatures(polyFeatures))
    }

    // Update Road Furniture SymbolLayer (Traffic Lights, STOP, Crossings, Cameras, Bumps)
    LaunchedEffect(mapRef, styleReady, roadFeatures, layers) {
        val style = mapRef?.style ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        val features = roadFeatures.mapNotNull { f ->
            if (!layers.isEnabled(f.type)) return@mapNotNull null
            Feature.fromGeometry(Point.fromLngLat(f.lon, f.lat)).apply {
                addStringProperty("icon", f.type.iconKey)
                addNumberProperty("priority", f.type.priority)
            }
        }
        style.getSourceAs<GeoJsonSource>(SRC_ROAD_FEATURES)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    // Update Rally Corner Grade Badges on the route when Rally Mode is active
    LaunchedEffect(mapRef, styleReady, rallyStagePlan, rallyModeEnabled) {
        val style = mapRef?.style ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        val fc = if (rallyModeEnabled && rallyStagePlan != null) {
            val pts = rallyStagePlan.corners.map { c ->
                Feature.fromGeometry(Point.fromLngLat(c.apexPoint.lon, c.apexPoint.lat)).apply {
                    addStringProperty("icon", c.grade.iconKey)
                    addNumberProperty("sort", c.grade.numericGrade)
                }
            }
            FeatureCollection.fromFeatures(pts)
        } else {
            FeatureCollection.fromFeatures(emptyArray())
        }
        style.getSourceAs<GeoJsonSource>(SRC_RALLY_CORNERS)?.setGeoJson(fc)
    }

    // Update destination marker
    LaunchedEffect(mapRef, styleReady, destinationPoint) {
        val style = mapRef?.style ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        val fc = if (destinationPoint != null) {
            FeatureCollection.fromFeature(Feature.fromGeometry(Point.fromLngLat(destinationPoint.lon, destinationPoint.lat)))
        } else {
            FeatureCollection.fromFeatures(emptyArray())
        }
        style.getSourceAs<GeoJsonSource>(SRC_DEST_PIN)?.setGeoJson(fc)
    }

    // Update user puck location & rotation + optional camera follow
    LaunchedEffect(mapRef, styleReady, userLocation, followUser, isNavigating) {
        val map = mapRef ?: return@LaunchedEffect
        val style = map.style ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        if (userLocation != null) {
            val feat = Feature.fromGeometry(Point.fromLngLat(userLocation.point.lon, userLocation.point.lat)).apply {
                addNumberProperty("bearing", userLocation.bearingDeg.toDouble())
            }
            style.getSourceAs<GeoJsonSource>(SRC_USER_PUCK)?.setGeoJson(FeatureCollection.fromFeature(feat))

            if (followUser) {
                val targetZoom = when {
                    !isNavigating -> 15.0
                    userLocation.speedKmh > 80.0 -> 15.2
                    userLocation.speedKmh > 45.0 -> 16.4
                    else -> 17.3
                }
                val pos = CameraPosition.Builder()
                    .target(LatLng(userLocation.point.lat, userLocation.point.lon))
                    .zoom(targetZoom)
                    .tilt(if (isNavigating) 52.0 else 0.0)
                    .bearing(if (isNavigating) userLocation.bearingDeg.toDouble() else 0.0)
                    .build()
                map.animateCamera(CameraUpdateFactory.newCameraPosition(pos), 600)
            }
        }
    }

    // Explicit Recenter camera request
    LaunchedEffect(cameraRequestToken) {
        if (cameraRequestToken == 0) return@LaunchedEffect
        val map = mapRef ?: return@LaunchedEffect
        val fix = userLocation ?: return@LaunchedEffect
        val pos = CameraPosition.Builder()
            .target(LatLng(fix.point.lat, fix.point.lon))
            .zoom(if (latestIsNavigating) 16.8 else 15.2)
            .tilt(if (latestIsNavigating) 52.0 else 0.0)
            .bearing(if (latestIsNavigating) fix.bearingDeg.toDouble() else 0.0)
            .build()
        map.animateCamera(CameraUpdateFactory.newCameraPosition(pos), 650)
    }

    // Fit camera bounds to route preview
    LaunchedEffect(fitBoundsRequestToken) {
        if (fitBoundsRequestToken == 0) return@LaunchedEffect
        val map = mapRef ?: return@LaunchedEffect
        val pts = routeComparison?.activeRoute?.shape.orEmpty() +
            routeComparison?.baselineMainRoute?.shape.orEmpty()
        if (pts.size < 2) return@LaunchedEffect
        val b = GeoUtils.boundingBoxOf(pts)
        val bounds = LatLngBounds.Builder()
            .include(LatLng(b.south, b.west))
            .include(LatLng(b.north, b.east))
            .build()
        map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, 120, 260, 120, 420), 750)
    }

    AndroidView(
        factory = {
            mapView.apply {
                getMapAsync { map ->
                    mapRef = map
                    map.uiSettings.isCompassEnabled = false
                    map.uiSettings.isAttributionEnabled = true
                    map.uiSettings.isLogoEnabled = false

                    // Default initial camera centered on Athens, Greece until GPS fix arrives
                    map.cameraPosition = CameraPosition.Builder()
                        .target(LatLng(37.9838, 23.7275))
                        .zoom(12.5)
                        .build()

                    map.addOnCameraMoveStartedListener { reason ->
                        if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE && latestFollowUser) {
                            latestOnPan()
                        }
                    }

                    map.addOnCameraIdleListener {
                        if (styleReady) {
                            val b = map.projection.visibleRegion.latLngBounds
                            latestOnBounds(
                                BoundingBox(b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast)
                            )
                        }
                    }

                    map.addOnMapLongClickListener { latLng ->
                        latestOnLongPress(LatLngPoint(latLng.latitude, latLng.longitude))
                        true
                    }

                    // Tap any alternate route polyline directly on the map to select it!
                    map.addOnMapClickListener { latLng ->
                        val comp = latestRouteComparison
                        if (comp != null && !latestIsNavigating) {
                            val tapped = LatLngPoint(latLng.latitude, latLng.longitude)
                            val zoom = map.cameraPosition.zoom
                            val thresholdMeters = (60_000.0 / Math.pow(2.0, zoom)).coerceIn(28.0, 220.0)
                            val best = comp.allSelectableRoutes
                                .filter { it.shape.size >= 2 }
                                .map { r -> r to GeoUtils.snapToPolyline(tapped, r.shape).second }
                                .minByOrNull { it.second }
                            if (best != null && best.second <= thresholdMeters && best.first.id != comp.activeRoute.id) {
                                latestOnSelectRoute(best.first.id)
                                return@addOnMapClickListener true
                            }
                        }
                        false
                    }
                }
            }
        },
        modifier = modifier,
    )
}

private fun setupManagedLayers(style: Style) {
    // Register crisp Canvas-drawn icons
    MapIconFactory.createAll().forEach { (key, bmp) ->
        style.addImage(key, bmp)
    }

    // Empty GeoJSON sources
    style.addSource(GeoJsonSource(SRC_BASELINE_ROUTE))
    style.addSource(GeoJsonSource(SRC_ALT_ROUTES))
    style.addSource(GeoJsonSource(SRC_ACTIVE_ROUTE))
    style.addSource(GeoJsonSource(SRC_CONGESTION))
    style.addSource(GeoJsonSource(SRC_AVOID_ZONES))
    style.addSource(GeoJsonSource(SRC_ROAD_FEATURES))
    style.addSource(GeoJsonSource(SRC_RALLY_CORNERS))
    style.addSource(GeoJsonSource(SRC_DEST_PIN))
    style.addSource(GeoJsonSource(SRC_USER_PUCK))

    // Avoidance zones (crimson translucent circles)
    style.addLayer(
        FillLayer(LYR_AVOID_FILL, SRC_AVOID_ZONES).apply {
            setProperties(
                PropertyFactory.fillColor(Color.parseColor("#44EF4444")),
            )
        }
    )
    style.addLayer(
        LineLayer(LYR_AVOID_BORDER, SRC_AVOID_ZONES).apply {
            setProperties(
                PropertyFactory.lineColor(Color.parseColor("#EF4444")),
                PropertyFactory.lineWidth(2f),
                PropertyFactory.lineDasharray(arrayOf(2f, 2f)),
            )
        }
    )

    // Baseline main road (grey comparison line)
    style.addLayer(
        LineLayer(LYR_BASELINE_CASING, SRC_BASELINE_ROUTE).apply {
            setProperties(
                PropertyFactory.lineColor(Color.parseColor("#1E293B")),
                PropertyFactory.lineWidth(9f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            )
        }
    )
    style.addLayer(
        LineLayer(LYR_BASELINE_ROUTE, SRC_BASELINE_ROUTE).apply {
            setProperties(
                PropertyFactory.lineColor(Color.parseColor("#94A3B8")),
                PropertyFactory.lineWidth(5f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                PropertyFactory.lineOpacity(0.8f),
            )
        }
    )

    // Alternate routes (clickable candidate corridors rendered distinctly)
    style.addLayer(
        LineLayer(LYR_ALT_ROUTES, SRC_ALT_ROUTES).apply {
            setProperties(
                PropertyFactory.lineColor(Color.parseColor("#94A3B8")),
                PropertyFactory.lineWidth(6.5f),
                PropertyFactory.lineOpacity(0.85f),
                PropertyFactory.lineDasharray(arrayOf(1.8f, 1.0f)),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            )
        }
    )

    // Active route casing & vivid core
    style.addLayer(
        LineLayer(LYR_ACTIVE_CASING, SRC_ACTIVE_ROUTE).apply {
            setProperties(
                PropertyFactory.lineColor(Color.parseColor("#0B1120")),
                PropertyFactory.lineWidth(12f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            )
        }
    )
    style.addLayer(
        LineLayer(LYR_ACTIVE_ROUTE, SRC_ACTIVE_ROUTE).apply {
            setProperties(
                PropertyFactory.lineColor(Color.parseColor("#38BDF8")),
                PropertyFactory.lineWidth(7.5f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            )
        }
    )

    // Congested stretches overlay (orange/red)
    style.addLayer(
        LineLayer(LYR_CONGESTION_LINE, SRC_CONGESTION).apply {
            setFilter(Expression.eq(Expression.geometryType(), Expression.literal("LineString")))
            setProperties(
                PropertyFactory.lineColor(
                    Expression.match(
                        Expression.get("severity"),
                        Expression.literal(2), Expression.color(Color.parseColor("#F59E0B")),
                        Expression.literal(3), Expression.color(Color.parseColor("#EF4444")),
                        Expression.literal(4), Expression.color(Color.parseColor("#991B1B")),
                        Expression.color(Color.parseColor("#F97316")),
                    )
                ),
                PropertyFactory.lineWidth(8.5f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            )
        }
    )

    // Road furniture icons (visible from zoom 13+)
    style.addLayer(
        SymbolLayer(LYR_ROAD_FEATURES, SRC_ROAD_FEATURES).apply {
            minZoom = 12.8f
            setProperties(
                PropertyFactory.iconImage(Expression.get("icon")),
                PropertyFactory.iconSize(
                    Expression.interpolate(
                        Expression.linear(),
                        Expression.zoom(),
                        Expression.stop(13, 0.42f),
                        Expression.stop(15, 0.58f),
                        Expression.stop(17, 0.72f),
                    )
                ),
                PropertyFactory.iconAllowOverlap(false),
                PropertyFactory.iconIgnorePlacement(false),
                PropertyFactory.symbolSortKey(Expression.get("priority")),
            )
        }
    )

    // Traffic jam / manual block icons
    style.addLayer(
        SymbolLayer(LYR_CONGESTION_PT, SRC_CONGESTION).apply {
            setFilter(Expression.eq(Expression.geometryType(), Expression.literal("Point")))
            setProperties(
                PropertyFactory.iconImage(MapIconFactory.ICON_TRAFFIC_JAM),
                PropertyFactory.iconSize(0.75f),
                PropertyFactory.iconAllowOverlap(true),
            )
        }
    )

    // Rally pacenote corner grade badges
    style.addLayer(
        SymbolLayer(LYR_RALLY_CORNERS, SRC_RALLY_CORNERS).apply {
            minZoom = 11.2f
            setProperties(
                PropertyFactory.iconImage(Expression.get("icon")),
                PropertyFactory.iconSize(
                    Expression.interpolate(
                        Expression.linear(),
                        Expression.zoom(),
                        Expression.stop(11.5, 0.45f),
                        Expression.stop(14, 0.65f),
                        Expression.stop(17, 0.85f),
                    )
                ),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
                PropertyFactory.symbolSortKey(Expression.get("sort")),
            )
        }
    )

    // Destination pin
    style.addLayer(
        SymbolLayer(LYR_DEST_PIN, SRC_DEST_PIN).apply {
            setProperties(
                PropertyFactory.iconImage(MapIconFactory.ICON_DEST_PIN),
                PropertyFactory.iconSize(0.78f),
                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
            )
        }
    )

    // Live GPS directional puck
    style.addLayer(
        SymbolLayer(LYR_USER_PUCK, SRC_USER_PUCK).apply {
            setProperties(
                PropertyFactory.iconImage(MapIconFactory.ICON_USER_PUCK),
                PropertyFactory.iconSize(0.68f),
                PropertyFactory.iconRotate(Expression.get("bearing")),
                PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
            )
        }
    )
}
