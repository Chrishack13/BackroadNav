package gr.chrishack.backroadnav.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import gr.chrishack.backroadnav.data.UserSettings
import gr.chrishack.backroadnav.data.formattedDistance
import gr.chrishack.backroadnav.model.*
import gr.chrishack.backroadnav.myspoti.MySpotiConnectionStatus
import gr.chrishack.backroadnav.myspoti.MySpotiFilter
import gr.chrishack.backroadnav.myspoti.MySpotiState
import gr.chrishack.backroadnav.rally.RallyAggressionMode
import gr.chrishack.backroadnav.ui.theme.*

@Composable
fun SearchOverlay(
    query: String,
    results: List<PlaceResult>,
    isSearching: Boolean,
    recentPlaces: List<PlaceResult>,
    savedPlaces: List<PlaceResult>,
    homePlace: PlaceResult?,
    workPlace: PlaceResult?,
    onQueryChange: (String) -> Unit,
    onQuickCategory: (String) -> Unit = onQueryChange,
    onSelectPlace: (PlaceResult) -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NavNavy.copy(alpha = 0.98f))
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Διεύθυνση, πόλη, χωριό ή POI...") },
            leadingIcon = {
                IconButton(onClick = onClose) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Πίσω")
                }
            },
            trailingIcon = {
                if (isSearching) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = NavPrimary)
                } else if (query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Rounded.Clear, contentDescription = "Καθαρισμός")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(18.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = NavSurface,
                unfocusedContainerColor = NavSurface,
                focusedBorderColor = NavPrimary,
                unfocusedBorderColor = Color.White.copy(alpha = 0.14f),
            ),
        )

        // Quick nearby category & Greek mountain pass chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(
                Triple("Βενζινάδικο", Icons.Rounded.LocalGasStation, NavAmber),
                Triple("Πάρκινγκ", Icons.Rounded.LocalParking, NavPrimary),
                Triple("Καφέ", Icons.Rounded.LocalCafe, Color(0xFFD97706)),
                Triple("Εστιατόριο", Icons.Rounded.Restaurant, NavEmerald),
                Triple("Πάρνηθα", Icons.Rounded.Terrain, NavEmerald),
                Triple("Πεντέλη", Icons.Rounded.Terrain, NavPurple),
            ).forEach { (label, icon, tint) ->
                Surface(
                    shape = RoundedCornerShape(50),
                    color = NavSurfaceHigh,
                    border = androidx.compose.foundation.BorderStroke(1.dp, tint.copy(alpha = 0.35f)),
                    modifier = Modifier.clickable { onQuickCategory(label) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(15.dp))
                        Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Quick Home / Work shortcuts
        if (query.isBlank() && (homePlace != null || workPlace != null)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                homePlace?.let { home ->
                    AssistChip(
                        onClick = { onSelectPlace(home) },
                        label = { Text("Σπίτι") },
                        leadingIcon = { Icon(Icons.Rounded.Home, contentDescription = null, modifier = Modifier.size(18.dp), tint = NavEmerald) },
                    )
                }
                workPlace?.let { work ->
                    AssistChip(
                        onClick = { onSelectPlace(work) },
                        label = { Text("Εργασία") },
                        leadingIcon = { Icon(Icons.Rounded.Work, contentDescription = null, modifier = Modifier.size(18.dp), tint = NavAmber) },
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (query.isNotBlank()) {
                items(results, key = { it.id }) { place ->
                    val (catIcon, catTint) = categoryIconAndColor(place.category)
                    PlaceRow(place = place, icon = catIcon, iconTint = catTint, onClick = { onSelectPlace(place) })
                }
                if (!isSearching && results.isEmpty() && query.trim().length >= 2) {
                    item {
                        Text(
                            text = "Δεν βρέθηκαν αποτελέσματα για \"$query\"",
                            color = Color.White.copy(alpha = 0.6f),
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            } else {
                if (savedPlaces.isNotEmpty()) {
                    item {
                        Text("Αποθηκευμένα", color = NavEmerald, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
                    }
                    items(savedPlaces, key = { "saved_${it.id}" }) { place ->
                        PlaceRow(place = place, icon = Icons.Rounded.Bookmark, iconTint = NavEmerald, onClick = { onSelectPlace(place) })
                    }
                }
                if (recentPlaces.isNotEmpty()) {
                    item {
                        Text("Πρόσφατα", color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                    }
                    items(recentPlaces, key = { "rec_${it.id}" }) { place ->
                        PlaceRow(place = place, icon = Icons.Rounded.History, iconTint = Color.White.copy(alpha = 0.6f), onClick = { onSelectPlace(place) })
                    }
                }
                if (recentPlaces.isEmpty() && savedPlaces.isEmpty()) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Rounded.Explore, contentDescription = null, tint = NavPrimary.copy(alpha = 0.6f), modifier = Modifier.size(44.dp))
                            Text("Αναζητήστε προορισμό ή κρατήστε πατημένο στον χάρτη", color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaceRow(
    place: PlaceResult,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(NavSurface)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(iconTint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(20.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(place.name, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (place.subtitle.isNotBlank()) {
                Text(place.subtitle, color = Color.White.copy(alpha = 0.62f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        val distText = place.formattedDistance()
        if (distText != null) {
            Surface(
                color = iconTint.copy(alpha = 0.16f),
                shape = RoundedCornerShape(8.dp),
            ) {
                Text(
                    text = distText,
                    color = iconTint,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                )
            }
        } else {
            Icon(Icons.Rounded.NorthWest, contentDescription = null, tint = Color.White.copy(alpha = 0.35f), modifier = Modifier.size(18.dp))
        }
    }
}

private fun categoryIconAndColor(category: String): Pair<androidx.compose.ui.graphics.vector.ImageVector, Color> =
    when (category.lowercase()) {
        "fuel", "gas_station" -> Icons.Rounded.LocalGasStation to NavAmber
        "parking" -> Icons.Rounded.LocalParking to NavPrimary
        "cafe", "coffee_shop" -> Icons.Rounded.LocalCafe to Color(0xFFD97706)
        "restaurant", "fast_food" -> Icons.Rounded.Restaurant to NavEmerald
        "peak", "mountain_pass", "saddle" -> Icons.Rounded.Terrain to NavEmerald
        "village", "town", "city", "suburb" -> Icons.Rounded.LocationCity to NavPurple
        else -> Icons.Rounded.LocationOn to NavPrimary
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LayersBottomSheet(
    mapTheme: MapThemeStyle,
    layers: LayerVisibility,
    manualBlocksCount: Int,
    hasTomTomKey: Boolean,
    onSelectTheme: (MapThemeStyle) -> Unit,
    onUpdateLayers: (LayerVisibility) -> Unit,
    onClearManualBlocks: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = NavSurface,
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Επίπεδα Χάρτη & Σήμανσης", fontSize = 18.sp, fontWeight = FontWeight.Bold)

            // Map theme selector
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MapThemeStyle.entries.forEach { theme ->
                    val selected = theme == mapTheme
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectTheme(theme) },
                        label = { Text(theme.labelEl, fontSize = 11.sp, maxLines = 1) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.1f))

            LayerToggleRow("Ζωντανή Κίνηση (TomTom Flow)", if (hasTomTomKey) "Ενεργό Live API" else "Χρειάζεται δωρεάν key στις Ρυθμίσεις", Icons.Rounded.Traffic, NavDanger, layers.liveTraffic) {
                onUpdateLayers(layers.copy(liveTraffic = it))
                if (it && !hasTomTomKey) onOpenSettings()
            }
            LayerToggleRow("Φανάρια", "Φωτεινοί σηματοδότες OSM", Icons.Rounded.Lightbulb, Color(0xFF22C55E), layers.trafficLights) {
                onUpdateLayers(layers.copy(trafficLights = it))
            }
            LayerToggleRow("Σήματα STOP", "Υποχρεωτική διακοπή πορείας", Icons.Rounded.Dangerous, Color(0xFFDC2626), layers.stopSigns) {
                onUpdateLayers(layers.copy(stopSigns = it))
            }
            LayerToggleRow("Διαβάσεις Πεζών", "Ζέμπρες & περάσματα", Icons.Rounded.DirectionsWalk, Color(0xFF3B82F6), layers.crossings) {
                onUpdateLayers(layers.copy(crossings = it))
            }
            LayerToggleRow("Προτεραιότητα (Give Way)", "Ανάποδο τρίγωνο παραχώρησης", Icons.Rounded.ChangeHistory, Color(0xFFF97316), layers.giveWay) {
                onUpdateLayers(layers.copy(giveWay = it))
            }
            LayerToggleRow("Κάμερες Ταχύτητας", "Φωνητική ειδοποίηση στα 260μ", Icons.Rounded.Speed, Color(0xFFF59E0B), layers.speedCameras) {
                onUpdateLayers(layers.copy(speedCameras = it))
            }
            LayerToggleRow("Σαμαράκια / Μειωτήρες", "Εμπόδια επιβράδυνσης", Icons.Rounded.Waves, Color(0xFFEAB308), layers.speedBumps) {
                onUpdateLayers(layers.copy(speedBumps = it))
            }

            if (manualBlocksCount > 0) {
                OutlinedButton(
                    onClick = onClearManualBlocks,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = NavDanger),
                ) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Καθαρισμός μπλοκαρισμάτων ($manualBlocksCount)")
                }
            }
        }
    }
}

@Composable
private fun LayerToggleRow(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsBottomSheet(
    settings: UserSettings,
    mySpotiState: MySpotiState,
    apiKeyTestStatus: String?,
    isTestingApiKey: Boolean,
    onSaveTomTomKey: (String) -> Unit,
    onTestTomTomKey: (String) -> Unit,
    onToggleTrafficDemo: (Boolean) -> Unit,
    onUpdateTuning: (RoutingTuning) -> Unit,
    onSaveValhallaUrl: (String) -> Unit,
    onSelectVoiceLanguage: (VoiceLanguage) -> Unit,
    onReconnectMySpoti: () -> Unit,
    onToggleMySpotiOverlay: () -> Unit,
    onToggleRallyMode: (Boolean) -> Unit,
    onSelectRallyAggression: (RallyAggressionMode) -> Unit,
    onChangeRallyLeadSec: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var keyDraft by remember(settings.tomTomApiKey) { mutableStateOf(settings.tomTomApiKey) }
    var showKey by remember { mutableStateOf(false) }
    var valhallaDraft by remember(settings.valhallaEndpoint) { mutableStateOf(settings.valhallaEndpoint) }
    val tuning = settings.tuning

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = NavSurface,
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Ρυθμίσεις & Προφίλ Δρομολόγησης", fontSize = 18.sp, fontWeight = FontWeight.Bold)

            // TomTom Free API key card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(NavSurfaceHigh)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Live Κίνηση (TomTom Free API)", fontWeight = FontWeight.Bold, color = NavPrimary, fontSize = 14.sp)
                    TextButton(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://developer.tomtom.com/")).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                })
                            }
                        },
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Text("Δωρεάν Key ↗", fontSize = 12.sp, color = NavEmerald)
                    }
                }
                Text(
                    "Πώς να πάρεις ΔΩΡΕΑΝ δεδομένα κίνησης (χωρίς κάρτα):\n" +
                        "1. Μπες στο developer.tomtom.com & φτιάξε δωρεάν λογαριασμό.\n" +
                        "2. Αντέγραψε το API Key από το Dashboard.\n" +
                        "3. Επικόλλησε το εδώ → Αποθήκευση → Δοκιμή Key.",
                    fontSize = 11.sp,
                    color = Color.White.copy(alpha = 0.72f),
                    lineHeight = 16.sp,
                )
                OutlinedTextField(
                    value = keyDraft,
                    onValueChange = { keyDraft = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("TomTom API Key") },
                    singleLine = true,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showKey = !showKey }) {
                            Icon(if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, contentDescription = null)
                        }
                    },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onSaveTomTomKey(keyDraft) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Αποθήκευση")
                    }
                    OutlinedButton(
                        onClick = { onTestTomTomKey(keyDraft) },
                        enabled = !isTestingApiKey && keyDraft.isNotBlank(),
                        modifier = Modifier.weight(1f),
                    ) {
                        if (isTestingApiKey) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Text("Δοκιμή Key")
                        }
                    }
                }
                apiKeyTestStatus?.let { status ->
                    Text(
                        text = status,
                        fontSize = 12.sp,
                        color = if (status.startsWith("OK")) NavEmerald else NavDanger,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                HorizontalDivider(color = Color.White.copy(alpha = 0.1f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Demo Προσομοίωση Κίνησης", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text("Δοκιμάστε reroute παράκαμψης χωρίς API key", fontSize = 11.sp, color = Color.White.copy(alpha = 0.6f))
                    }
                    Switch(checked = settings.trafficDemoMode, onCheckedChange = onToggleTrafficDemo)
                }
            }

            // Rally Co-Driver Settings Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(NavSurfaceHigh)
                    .border(1.dp, NavAmber.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.Flag, contentDescription = null, tint = NavAmber, modifier = Modifier.size(18.dp))
                        Text("Συνοδηγός Ράλι (Pacenotes)", fontWeight = FontWeight.Bold, color = NavAmber, fontSize = 14.sp)
                    }
                    Switch(checked = settings.rallyModeEnabled, onCheckedChange = onToggleRallyMode)
                }
                Text(
                    "Αναλύει τη γεωμετρία κάθε στροφής, υπολογίζει γωνία, ακτίνα, προτεινόμενη ταχύτητα και συμβουλές γκαζιού/φρένου σε πραγματικό χρόνο.",
                    fontSize = 11.sp,
                    color = Color.White.copy(alpha = 0.68f),
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RallyAggressionMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.rallyAggression == mode,
                            onClick = { onSelectRallyAggression(mode) },
                            label = { Text(if (mode == RallyAggressionMode.ATTACK) "Attack" else mode.labelEl, fontSize = 11.sp, maxLines = 1) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Προειδοποίηση Συνοδηγού (χρόνος)", fontSize = 12.sp, color = Color.White.copy(alpha = 0.9f))
                        Text("%.1f δευτ.".format(settings.rallyCalloutLeadSec), fontSize = 12.sp, color = NavAmber, fontWeight = FontWeight.Bold)
                    }
                    Slider(
                        value = settings.rallyCalloutLeadSec,
                        onValueChange = onChangeRallyLeadSec,
                        valueRange = 2.5f..6.5f,
                    )
                }
            }

            // Vehicle & Profile Tuning
            Text("Όχημα & Ρύθμιση Στενών / Επαρχιακών", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = NavEmerald)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                VehicleMode.entries.forEach { vm ->
                    FilterChip(
                        selected = tuning.vehicleMode == vm,
                        onClick = { onUpdateTuning(tuning.copy(vehicleMode = vm)) },
                        label = { Text(vm.labelEl) },
                        leadingIcon = {
                            Icon(
                                if (vm == VehicleMode.CAR) Icons.Rounded.DirectionsCar else Icons.Rounded.TwoWheeler,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            SliderSetting("Αποφυγή Εθνικών / Αυτοκινητόδρομων", tuning.highwayAvoidance) {
                onUpdateTuning(tuning.copy(highwayAvoidance = it))
            }
            SliderSetting("Προτίμηση Στενών / Παράδρομων", tuning.sideStreetPreference) {
                onUpdateTuning(tuning.copy(sideStreetPreference = it))
            }
            SliderSetting("Ευαισθησία Παράκαμψης Κίνησης", tuning.trafficSensitivity) {
                onUpdateTuning(tuning.copy(trafficSensitivity = it))
            }

            CompactSwitch("Αυτόματο Reroute στην Κίνηση", tuning.autoRerouteOnTraffic) {
                onUpdateTuning(tuning.copy(autoRerouteOnTraffic = it))
            }
            CompactSwitch("Αποφυγή Διοδίων", tuning.avoidTolls) {
                onUpdateTuning(tuning.copy(avoidTolls = it))
            }
            CompactSwitch("Αποφυγή Χωματόδρομων", tuning.avoidUnpaved) {
                onUpdateTuning(tuning.copy(avoidUnpaved = it))
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.1f))

            // Voice language
            Text("Γλώσσα Φωνητικής Καθοδήγησης", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                VoiceLanguage.entries.forEach { lang ->
                    FilterChip(
                        selected = settings.voiceLanguage == lang,
                        onClick = { onSelectVoiceLanguage(lang) },
                        label = { Text(lang.labelEl) },
                    )
                }
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.1f))

            // MySpoti / Orpheon plugin status
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(NavSurfaceHigh)
                    .border(1.dp, Color(0x441DB954), RoundedCornerShape(14.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("MySpoti / Orpheon Plugin", fontWeight = FontWeight.Bold, color = Color(0xFF1DB954), fontSize = 14.sp)
                val statusLabel = when (mySpotiState.status) {
                    MySpotiConnectionStatus.CONNECTED -> "Συνδεδεμένο (${mySpotiState.installedPackage})"
                    MySpotiConnectionStatus.CONNECTING -> "Σύνδεση..."
                    MySpotiConnectionStatus.INSTALLED_IDLE -> "Εγκατεστημένο (${mySpotiState.installedPackage}) — σε αναμονή"
                    MySpotiConnectionStatus.NOT_INSTALLED -> "Δεν βρέθηκε MySpoti / Orpheon"
                }
                Text(statusLabel, fontSize = 12.sp, color = Color.White.copy(alpha = 0.8f))
                Text(
                    "Συνδέεται αποκλειστικά στο app.myspoti.host.android.PlaybackService — χωρίς δικαιώματα ειδοποιήσεων.",
                    fontSize = 10.sp,
                    color = Color.White.copy(alpha = 0.55f),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onReconnectMySpoti) {
                        Text("Επανασύνδεση", fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = onToggleMySpotiOverlay) {
                        Text(if (settings.showMySpotiOverlay) "Απόκρυψη Bar" else "Εμφάνιση Bar", fontSize = 12.sp)
                    }
                }
                if (mySpotiState.status == MySpotiConnectionStatus.NOT_INSTALLED) {
                    TextButton(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(MySpotiFilter.ORPHEON_GITHUB_URL)).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                })
                            }
                        },
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Text("Λήψη Orpheon / MySpoti από GitHub ↗", color = Color(0xFF1DB954), fontSize = 12.sp)
                    }
                }
            }

            // Custom Valhalla endpoint (advanced)
            Text("Valhalla Routing Server (Open-Source)", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White.copy(alpha = 0.78f))
            OutlinedTextField(
                value = valhallaDraft,
                onValueChange = { valhallaDraft = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                textStyle = LocalTextStyle.current.copy(fontSize = 12.sp),
            )
            OutlinedButton(
                onClick = { onSaveValhallaUrl(valhallaDraft) },
                modifier = Modifier.align(Alignment.End),
            ) {
                Text("Εφαρμογή Server", fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun SliderSetting(
    title: String,
    value: Float,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, fontSize = 12.sp, color = Color.White.copy(alpha = 0.9f))
            Text("${(value * 100).toInt()}%", fontSize = 12.sp, color = NavPrimary, fontWeight = FontWeight.Bold)
        }
        Slider(value = value, onValueChange = onValueChange, valueRange = 0f..1f)
    }
}

@Composable
private fun CompactSwitch(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 13.sp, color = Color.White)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LongPressActionSheet(
    place: PlaceResult,
    onNavigateHere: () -> Unit,
    onBlockTrafficHere: () -> Unit,
    onSaveFavorite: () -> Unit,
    onSetHome: () -> Unit,
    onSetWork: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = NavSurface,
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(place.name, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            if (place.subtitle.isNotBlank()) {
                Text(place.subtitle, fontSize = 12.sp, color = Color.White.copy(alpha = 0.65f))
            }
            Button(
                onClick = onNavigateHere,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = NavEmerald),
            ) {
                Icon(Icons.Rounded.Navigation, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Πλοήγηση εδώ", fontWeight = FontWeight.Bold)
            }
            Button(
                onClick = onBlockTrafficHere,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = NavDanger),
            ) {
                Icon(Icons.Rounded.Block, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Αποφυγή κίνησης εδώ (Μπλοκάρισμα)")
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onSaveFavorite, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Bookmark, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Αγαπημένο", fontSize = 11.sp)
                }
                OutlinedButton(onClick = onSetHome, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Home, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Σπίτι", fontSize = 11.sp)
                }
                OutlinedButton(onClick = onSetWork, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Work, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Εργασία", fontSize = 11.sp)
                }
            }
        }
    }
}
