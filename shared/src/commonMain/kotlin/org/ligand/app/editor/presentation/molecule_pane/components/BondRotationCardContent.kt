package org.ligand.app.editor.presentation.molecule_pane.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import org.ligand.app.editor.presentation.molecule_pane.MoleculePaneAction
import org.ligand.app.editor.presentation.molecule_pane.MoleculePaneState
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun BondRotationCardContent(
    modifier: Modifier = Modifier,
    state: MoleculePaneState,
    onAction: (MoleculePaneAction) -> Unit,
) {
    val rotation = state.bondRotation ?: return
    Column(modifier = modifier.fillMaxWidth()) {
        // --- ROTATION DIAL ---
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp),
            contentAlignment = Alignment.Center
        ) {
            VernierTorsionDial(
                angleDegrees = rotation.angleDegrees.toFloat(),
                onAngleChange = { angle, isDragging ->
                    onAction(MoleculePaneAction.OnRotateBond(angle.toDouble(), isDragging))
                },
                modifier = Modifier.size(192.dp)
            )
        }

        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        )

        // --- ROTATING ATOM TOGGLE ---
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Rotating Atom",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            AtomSegmentedToggle(
                state = state,
                onSelect = { index ->
                    onAction(MoleculePaneAction.OnRotatingAtomSelection(index))
                },
                modifier = Modifier.width(100.dp)
            )
        }
    }
}

@Composable
private fun VernierTorsionDial(
    angleDegrees: Float,
    onAngleChange: (angleDegrees: Float, isDragging: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentOnAngleChange by rememberUpdatedState(onAngleChange)
    val textMeasurer = rememberTextMeasurer()

    val colorScheme = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography

    val majorTickColor = colorScheme.onSurfaceVariant
    val minorTickColor = colorScheme.outlineVariant
    val recessedDiscColor = colorScheme.surfaceContainer
    val trackInactiveColor = colorScheme.surfaceContainerHighest
    val activeArcColor = colorScheme.primary
    val thumbCutoutColor = colorScheme.surfaceContainerLow
    val thumbFillColor = colorScheme.onSurface
    val degreeLabelStyle = typography.labelSmall.copy(
        color = colorScheme.onSurfaceVariant,
        fontFeatureSettings = "tnum"
    )

    Box(
        modifier = modifier
            .pointerInput(Unit) {
                fun calculateAngle(position: Offset): Float {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val dx = position.x - center.x
                    val dy = position.y - center.y
                    return (Math.toDegrees(atan2(dy.toDouble(), dx.toDouble()))
                        .toFloat() + 90f + 360f) % 360f
                }

                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()

                    var lastAngle = calculateAngle(down.position)
                    currentOnAngleChange(lastAngle, true)

                    try {
                        drag(down.id) { change ->
                            change.consume()
                            lastAngle = calculateAngle(change.position)
                            currentOnAngleChange(lastAngle, true)
                        }
                    } finally {
                        currentOnAngleChange(lastAngle, false)
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val outerMajorTickRadius = 67.dp.toPx()
            val labelOrbitRadius = 81.dp.toPx()
            val trackRadius = 51.dp.toPx()
            val discRadius = 40.dp.toPx()

            // 10° Vernier Ticks, 60° Major Landmarks & Degree Labels
            for (deg in 0 until 360 step 10) {
                val isMajor = deg % 60 == 0
                val innerR = if (isMajor) 59.dp.toPx() else 60.dp.toPx()
                val outerR = if (isMajor) outerMajorTickRadius else 65.dp.toPx()
                val rad = Math.toRadians((deg - 90).toDouble())
                val cosA = cos(rad).toFloat()
                val sinA = sin(rad).toFloat()

                drawLine(
                    color = if (isMajor) majorTickColor else minorTickColor,
                    start = Offset(center.x + innerR * cosA, center.y + innerR * sinA),
                    end = Offset(center.x + outerR * cosA, center.y + outerR * sinA),
                    strokeWidth = if (isMajor) 1.5.dp.toPx() else 1.dp.toPx(),
                    cap = StrokeCap.Round
                )

                if (isMajor) {
                    val labelLayout = textMeasurer.measure(
                        text = "$deg°",
                        style = degreeLabelStyle
                    )
                    val labelCenter = Offset(
                        x = center.x + labelOrbitRadius * cosA,
                        y = center.y + labelOrbitRadius * sinA
                    )
                    drawText(
                        textLayoutResult = labelLayout,
                        topLeft = Offset(
                            x = labelCenter.x - labelLayout.size.width / 2f,
                            y = labelCenter.y - labelLayout.size.height / 2f
                        )
                    )
                }
            }

            // Recessed Inner Disc
            drawCircle(
                color = recessedDiscColor,
                radius = discRadius,
                center = center
            )

            // Base Track & Active Sweep Arc
            val strokePx = 3.dp.toPx()
            drawCircle(
                color = trackInactiveColor,
                radius = trackRadius,
                center = center,
                style = Stroke(width = strokePx)
            )
            drawArc(
                color = activeArcColor,
                startAngle = -90f,
                sweepAngle = angleDegrees,
                useCenter = false,
                topLeft = Offset(center.x - trackRadius, center.y - trackRadius),
                size = Size(trackRadius * 2f, trackRadius * 2f),
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )

            // Thumb handle
            val thumbRad = Math.toRadians((angleDegrees - 90f).toDouble())
            val thumbCenter = Offset(
                x = center.x + trackRadius * cos(thumbRad).toFloat(),
                y = center.y + trackRadius * sin(thumbRad).toFloat()
            )
            drawCircle(
                color = thumbCutoutColor,
                radius = 6.dp.toPx(),
                center = thumbCenter
            )
            drawCircle(
                color = thumbFillColor,
                radius = 4.5.dp.toPx(),
                center = thumbCenter
            )
        }

        // Angle
        Text(
            text = "${angleDegrees.roundToInt()}°",
            style = typography.titleLarge.copy(fontFeatureSettings = "tnum"),
            color = colorScheme.onSurface,
        )
    }
}

@Composable
private fun AtomSegmentedToggle(
    state: MoleculePaneState,
    onSelect: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val bondRotation = state.bondRotation ?: return
    val conformer = state.conformer ?: return
    val bond = conformer.bonds.getOrNull(bondRotation.bondIdx.toInt()) ?: return

    val colorScheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(6.dp)

    Row(
        modifier = modifier
            .height(30.dp)
            .clip(shape)
            .background(colorScheme.surfaceContainer)
            .border(1.dp, colorScheme.outlineVariant.copy(alpha = 0.6f), shape)
            .padding(2.dp)
    ) {
        val beginAtomIdx = bond.beginAtomIndex
        val beginAtom = conformer.atoms[beginAtomIdx.toInt()]
        val isBeginAtomSelected = beginAtomIdx == bondRotation.selectedRotatingAtomIdx
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(4.dp))
                .background(
                    if (isBeginAtomSelected) colorScheme.secondaryContainer else Color.Transparent
                )
                .clickable { onSelect(beginAtomIdx) },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = beginAtom.symbol,
                style = MaterialTheme.typography.labelMedium,
                color = if (isBeginAtomSelected) {
                    colorScheme.onSecondaryContainer
                } else {
                    colorScheme.onSurfaceVariant
                }
            )
        }

        val endAtomIdx = bond.endAtomIndex
        val endAtom = conformer.atoms[endAtomIdx.toInt()]
        val isEndAtomSelected = endAtomIdx == bondRotation.selectedRotatingAtomIdx
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(4.dp))
                .background(
                    if (isEndAtomSelected) colorScheme.secondaryContainer else Color.Transparent
                )
                .clickable { onSelect(endAtomIdx) },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = endAtom.symbol,
                style = MaterialTheme.typography.labelMedium,
                color = if (isEndAtomSelected) {
                    colorScheme.onSecondaryContainer
                } else {
                    colorScheme.onSurfaceVariant
                }
            )
        }
    }
}