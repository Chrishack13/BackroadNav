package gr.chrishack.backroadnav.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.AltRoute
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import gr.chrishack.backroadnav.model.RoadFeatureType
import gr.chrishack.backroadnav.model.UpcomingHazard
import gr.chrishack.backroadnav.rally.*
import gr.chrishack.backroadnav.ui.formatMeters
import gr.chrishack.backroadnav.ui.theme.*
import kotlin.math.roundToInt

/**
 * High-contrast motorsport Rally Co-Driver Cockpit HUD displayed at the top of the screen
 * during active Rally navigation:
 * - Grade badge (H, 90°, 1..6) + turn arrow
 * - Exact angle, radius, distance countdown & modifier pills (ΚΛΕΙΝΕΙ, ΑΝΟΙΓΕΙ, ΜΑΚΡΙΑ, ΜΕΣΑ ΣΕ, ΔΙΑΣΤΑΥΡΩΣΗ)
 * - Target corner speed + live speed delta
 * - 2nd upcoming corner preview strip
 * - Dynamic Throttle / Brake coaching bar with live pedal fill, Lateral G, and technique tip
 * - Quick pace chips (Ασφαλής / Sport / Attack) + instant Recalculate button
 */
@Composable
fun RallyCoDriverTopHud(
    rallyHud: RallyHudState,
    upcomingHazards: List<UpcomingHazard>,
    onSelectAggression: (RallyAggressionMode) -> Unit,
    onRecalculate: () -> Unit,
    onAcceptReroute: () -> Unit,
    onDismissReroute: () -> Unit,
    pendingRerouteSavedSec: Int,
    pendingRerouteReason: String?,
    hasPendingReroute: Boolean,
    modifier: Modifier = Modifier,
) {
    val active = rallyHud.activeCorner
    val next = rallyHud.nextCorner
    val gradeColor = active?.let { Color(android.graphics.Color.parseColor(it.grade.colorHex)) } ?: NavEmerald
    val advice = rallyHud.throttleAdvice
    val adviceColor = Color(android.graphics.Color.parseColor(advice.colorHex))

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Main Co-Driver Telemetry Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xF60A0F17))
                .border(1.5.dp, gradeColor.copy(alpha = 0.85f), RoundedCornerShape(20.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Row 1: Grade Box | Corner Details | Target Speed Box
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Giant Grade Box + directional icon
                Column(
                    modifier = Modifier
                        .size(width = 64.dp, height = 70.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(gradeColor),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (active != null) {
                        val turnIcon = when {
                            active.grade == RallyCornerGrade.HAIRPIN && active.direction == RallyDirection.LEFT -> Icons.Rounded.UTurnLeft
                            active.grade == RallyCornerGrade.HAIRPIN && active.direction == RallyDirection.RIGHT -> Icons.Rounded.UTurnRight
                            active.direction == RallyDirection.LEFT -> Icons.Rounded.TurnLeft
                            else -> Icons.Rounded.TurnRight
                        }
                        Icon(turnIcon, contentDescription = null, tint = Color(0xFF060B12), modifier = Modifier.size(28.dp))
                        Text(
                            text = active.grade.badgeText,
                            color = Color(0xFF060B12),
                            fontSize = if (active.grade == RallyCornerGrade.SQUARE_90) 17.sp else 24.sp,
                            fontWeight = FontWeight.Black,
                            lineHeight = 24.sp,
                        )
                    } else {
                        Icon(Icons.Rounded.Straight, contentDescription = null, tint = Color(0xFF060B12), modifier = Modifier.size(32.dp))
                        Text("GO", color = Color(0xFF060B12), fontSize = 18.sp, fontWeight = FontWeight.Black)
                    }
                }

                // Center Details
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = if (rallyHud.isInsideCorner) {
                            if (rallyHud.inExitHalf) "ΕΞΟΔΟΣ ΣΤΡΟΦΗΣ" else "ΜΕΣΑ ΣΤΗ ΣΤΡΟΦΗ"
                        } else if (active != null) {
                            formatMeters(rallyHud.distanceToActiveMeters)
                        } else {
                            "ΕΥΘΕΙΑ"
                        },
                        color = if (rallyHud.isInsideCorner) gradeColor else Color.White,
                        fontSize = if (rallyHud.isInsideCorner) 13.sp else 21.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                    )
                    Text(
                        text = active?.shortTitleEl()?.uppercase() ?: "ΤΕΡΜΑ ΓΚΑΖΙ — ΕΥΘΕΙΑ",
                        color = gradeColor,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (active != null) {
                        val angle = ((active.totalAngleDeg / 5.0).roundToInt() * 5).coerceIn(15, 240)
                        val radius = active.minRadiusMeters.roundToInt()
                        Text(
                            text = "Γωνία $angle° • R ${radius}μ • Μήκος ${active.arcLengthMeters.roundToInt()}μ",
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = 11.sp,
                            maxLines = 1,
                        )
                    }
                }

                // Target Speed Box
                val delta = rallyHud.speedDeltaKmh
                val deltaColor = when {
                    delta > 8 -> NavDanger
                    delta > 2 -> NavAmber
                    else -> NavEmerald
                }
                Column(
                    modifier = Modifier
                        .width(68.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF151F2E))
                        .border(1.5.dp, deltaColor, RoundedCornerShape(14.dp))
                        .padding(vertical = 6.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("ΣΤΟΧΟΣ", color = Color.White.copy(alpha = 0.55f), fontSize = 8.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = "${rallyHud.recommendedSpeedKmh}",
                        color = Color.White,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Black,
                        lineHeight = 25.sp,
                    )
                    Text(
                        text = if (delta >= 0) "+$delta" else "$delta",
                        color = deltaColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
            }

            // Modifier chips row (ΚΛΕΙΝΕΙ, ΑΝΟΙΓΕΙ, ΜΑΚΡΙΑ, ΜΕΣΑ ΣΕ, ΔΙΑΣΤΑΥΡΩΣΗ, STOP, ΦΑΝΑΡΙ)
            if (active != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (active.evolution == CornerEvolution.TIGHTENS) {
                        ModBadge("ΚΛΕΙΝΕΙ!", NavDanger)
                    } else if (active.evolution == CornerEvolution.OPENS) {
                        ModBadge("ΑΝΟΙΓΕΙ", NavEmerald)
                    }
                    if (active.isVeryLong) ModBadge("ΠΟΛΥ ΜΑΚΡΙΑ", NavAmber)
                    else if (active.isLong) ModBadge("ΜΑΚΡΙΑ", NavAmber)
                    if (active.linksIntoNext) ModBadge("ΜΕΣΑ ΣΕ →", NavPrimary)
                    rallyHud.upcomingJunctionText?.let { jText ->
                        ModBadge("⚠ $jText", Color(0xFFF97316))
                    }
                    upcomingHazards.take(2).forEach { h ->
                        val bg = when (h.feature.type) {
                            RoadFeatureType.SPEED_CAMERA -> Color(0xFFF59E0B)
                            RoadFeatureType.STOP_SIGN -> NavDanger
                            else -> NavPrimary
                        }
                        ModBadge("${h.feature.type.labelEl} ${h.distanceMeters.roundToInt()}μ", bg)
                    }
                }
            }

            // Dynamic Throttle / Brake Coaching Bar + Lateral G + Technique Tip
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(adviceColor.copy(alpha = 0.16f))
                    .border(1.dp, adviceColor.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            if (advice.isBraking) Icons.Rounded.Warning else Icons.Rounded.Speed,
                            contentDescription = null,
                            tint = adviceColor,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = advice.titleEl,
                            color = adviceColor,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Black,
                        )
                    }
                    val gVal = rallyHud.estimatedLateralG
                    val gText = if (gVal >= 0.05) {
                        "%.2fg".format(gVal)
                    } else if (rallyHud.requiredDecelMps2 >= 0.5) {
                        "-%.1f m/s²".format(rallyHud.requiredDecelMps2)
                    } else {
                        "${rallyHud.aggression.labelEl}"
                    }
                    Text(
                        text = gText,
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }

                // Pedal fill bar (0..100% throttle or full crimson brake bar)
                LinearProgressIndicator(
                    progress = { if (advice.isBraking) 1.0f else advice.throttleFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = adviceColor,
                    trackColor = Color.White.copy(alpha = 0.14f),
                )

                Text(
                    text = rallyHud.techniqueTip,
                    color = Color.White.copy(alpha = 0.86f),
                    fontSize = 10.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // 2nd Upcoming Corner Preview Strip
            if (next != null) {
                val gapM = (next.startDistMeters - (active?.endDistMeters ?: 0.0)).coerceAtLeast(0.0).roundToInt()
                val nextAngle = ((next.totalAngleDeg / 5.0).roundToInt() * 5).coerceIn(15, 240)
                val nextSpeed = next.targetSpeedKmh(rallyHud.aggression)
                val nextColor = Color(android.graphics.Color.parseColor(next.grade.colorHex))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White.copy(alpha = 0.06f))
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("Έπειτα ($gapM μ):", color = Color.White.copy(alpha = 0.6f), fontSize = 10.sp)
                    Text(
                        text = next.shortTitleEl(),
                        color = nextColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        text = "• $nextAngle° • $nextSpeed km/h",
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Pace Chips (Ασφαλής / Sport / Attack) + Instant Recalculate Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                RallyAggressionMode.entries.forEach { mode ->
                    val selected = mode == rallyHud.aggression
                    val mc = Color(android.graphics.Color.parseColor(mode.accentHex))
                    Surface(
                        color = if (selected) mc else Color.White.copy(alpha = 0.08f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, if (selected) mc else Color.White.copy(alpha = 0.14f)),
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onSelectAggression(mode) },
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 5.dp, horizontal = 2.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (mode == RallyAggressionMode.ATTACK) "Attack" else mode.labelEl,
                                color = if (selected) Color(0xFF060B12) else Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                            )
                        }
                    }
                }
                Surface(
                    color = NavPrimary.copy(alpha = 0.22f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, NavPrimary),
                    modifier = Modifier.clickable(onClick = onRecalculate),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Recalculate", tint = NavPrimary, modifier = Modifier.size(13.dp))
                        Text("Recalc", color = NavPrimary, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }
            }
        }

        // Live Traffic Reroute Alert banner (also visible in Rally mode)
        if (hasPendingReroute) {
            val savedMin = (pendingRerouteSavedSec / 60.0).roundToInt().coerceAtLeast(1)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xF57C2D12))
                    .border(1.dp, NavAmber, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.AutoMirrored.Rounded.AltRoute, contentDescription = null, tint = NavAmber)
                Column(modifier = Modifier.weight(1f)) {
                    Text("Παράκαμψη Κίνησης (-$savedMin λ.)", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text(pendingRerouteReason.orEmpty(), color = Color.White.copy(alpha = 0.8f), fontSize = 10.sp)
                }
                TextButton(onClick = onDismissReroute) {
                    Text("Όχι", color = Color.White.copy(alpha = 0.8f), fontSize = 11.sp)
                }
                Button(
                    onClick = onAcceptReroute,
                    colors = ButtonDefaults.buttonColors(containerColor = NavEmerald),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text("Αλλαγή", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun ModBadge(text: String, color: Color) {
    Surface(
        color = color.copy(alpha = 0.22f),
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, color.copy(alpha = 0.7f)),
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 9.sp,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Composable
fun RallyDisclaimerDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NavSurface,
        titleContentColor = NavAmber,
        textContentColor = Color.White,
        icon = { Icon(Icons.Rounded.Flag, contentDescription = null, tint = NavAmber, modifier = Modifier.size(32.dp)) },
        title = { Text("Λειτουργία Συνοδηγού Ράλι", fontWeight = FontWeight.Bold) },
        text = {
            Text(
                "Οι προτεινόμενες ταχύτητες, γωνίες και συμβουλές γκαζιού/φρένου υπολογίζονται αυτόματα από τη γεωμετρία OpenStreetMap για ενημερωτικό σκοπό.\n\n" +
                    "Δεν λαμβάνουν υπόψη υγρασία, χαλίκι, κίνηση στο αντίθετο ρεύμα ή κατάσταση οδοστρώματος. " +
                    "Να οδηγείτε πάντα με ασφάλεια, εντός ορίων ΚΟΚ και ανάλογα με τις συνθήκες του δρόμου.",
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = NavAmber),
            ) {
                Text("Κατάλαβα — Ενεργοποίηση", color = Color(0xFF0A0F17), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Άκυρο", color = Color.White.copy(alpha = 0.7f))
            }
        },
    )
}
