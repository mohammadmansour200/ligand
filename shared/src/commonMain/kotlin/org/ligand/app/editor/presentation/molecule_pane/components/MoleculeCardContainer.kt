package org.ligand.app.editor.presentation.molecule_pane.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ligand.shared.generated.resources.Res
import ligand.shared.generated.resources.close
import ligand.shared.generated.resources.info
import org.jetbrains.compose.resources.vectorResource
import org.ligand.app.core.presentation.IconWithTooltip
import org.ligand.app.editor.presentation.molecule_pane.MoleculePaneAction
import org.ligand.app.editor.presentation.molecule_pane.MoleculePaneState

private enum class MoleculeCardMode {
    CollapsedInfo,
    Properties,
    BondRotation,
}

@Composable
fun BoxScope.MoleculeCardContainer(
    modifier: Modifier = Modifier,
    state: MoleculePaneState,
    onAction: (MoleculePaneAction) -> Unit,
) {
    var propertiesExpanded by remember { mutableStateOf(true) }

    val activeMode = when {
        state.bondRotation != null -> MoleculeCardMode.BondRotation
        propertiesExpanded -> MoleculeCardMode.Properties
        else -> MoleculeCardMode.CollapsedInfo
    }

    AnimatedContent(
        targetState = activeMode,
        modifier = modifier
            .align(Alignment.BottomEnd)
            .padding(16.dp),
        contentAlignment = Alignment.BottomEnd,
        transitionSpec = {
            if (targetState == MoleculeCardMode.CollapsedInfo) {
                (fadeIn(tween(180)) + scaleIn(initialScale = 0.85f, animationSpec = tween(180)))
                    .togetherWith(slideOutVertically(tween(160)) { it / 3 } + fadeOut(tween(140)))
            } else {
                (slideInVertically(tween(200)) { it / 4 } + fadeIn(tween(200)))
                    .togetherWith(
                        fadeOut(tween(140)) + scaleOut(
                            targetScale = 0.96f,
                            animationSpec = tween(140)
                        )
                    )
            }.using(SizeTransform(clip = false))
        },
        label = "MoleculeCardContainer"
    ) { mode ->
        when (mode) {
            MoleculeCardMode.CollapsedInfo -> {
                FilledTonalIconButton(onClick = { propertiesExpanded = true }) {
                    IconWithTooltip(
                        icon = vectorResource(Res.drawable.info),
                        text = "Show molecule info"
                    )
                }
            }

            MoleculeCardMode.Properties -> {
                MoleculeCard(
                    title = "Molecule Analysis",
                    onClose = { propertiesExpanded = false },
                    modifier = Modifier
                        .widthIn(max = 320.dp)
                        .heightIn(max = 300.dp)
                ) {
                    MoleculeAnalysisCardContent(
                        state = state
                    )
                }
            }

            MoleculeCardMode.BondRotation -> {
                MoleculeCard(
                    title = "Bond Rotation",
                    onClose = { onAction(MoleculePaneAction.OnClearBondRotation) },
                    modifier = Modifier.width(296.dp)
                ) {
                    BondRotationCardContent(
                        state = state,
                        onAction = { onAction(it) }
                    )
                }
            }
        }
    }
}

@Composable
private fun MoleculeCard(
    title: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    ElevatedCard(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 6.dp)
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onClose) {
                    IconWithTooltip(
                        icon = vectorResource(Res.drawable.close),
                        text = "Close",
                        iconModifier = Modifier.size(18.dp)
                    )
                }
            }

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )

            content()
        }
    }
}