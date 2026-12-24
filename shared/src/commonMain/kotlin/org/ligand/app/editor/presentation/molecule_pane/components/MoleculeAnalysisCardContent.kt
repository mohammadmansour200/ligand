package org.ligand.app.editor.presentation.molecule_pane.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import ligand.shared.generated.resources.Res
import ligand.shared.generated.resources.error
import org.jetbrains.compose.resources.vectorResource
import org.ligand.app.core.domain.NetworkError
import org.ligand.app.core.utils.truncateTo
import org.ligand.app.editor.presentation.drawing_pane.modifier.fadingEdges
import org.ligand.app.editor.presentation.molecule_pane.MoleculePaneState
import org.ligand.app.editor.presentation.molecule_pane.modifier.shimmer

@Composable
fun MoleculeAnalysisCardContent(
    state: MoleculePaneState,
) {
    when {
        state.propertiesError != null -> CompactErrorNotice(
            modifier = Modifier.padding(
                16.dp
            )
        )

        else -> MoleculePropertiesTable(state)
    }
}

@Composable
private fun CompactErrorNotice(
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            vectorResource(Res.drawable.error),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = "This structure isn't chemically valid",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.error
        )
    }
}


@Composable
private fun MoleculePropertiesTable(state: MoleculePaneState) {
    val scrollState = rememberScrollState()
    Column(
        modifier = Modifier
            .fadingEdges(
                scrollState = scrollState,
                isVertical = true,
                edgeColor = MaterialTheme.colorScheme.surface
            )
            .padding(horizontal = 16.dp)
            .verticalScroll(scrollState)
    ) {
        state.properties?.let { properties ->
            val namesError = when (state.namesError) {
                NetworkError.NoInternet -> "No internet connection"
                NetworkError.RequestTimeout -> "Connection timed out"
                NetworkError.TooManyRequests -> "Too many requests — try again in a moment"
                else -> "Couldn't load name"
            }

            val iupacName = state.properties.iupacName ?: namesError
            TableRow(
                label = "IUPAC Name",
                value = iupacName,
                stacked = true,
                isLoading = state.isNamesLoading
            )

            val synonym = state.properties.synonym
            if (synonym != null && !synonym.equals(iupacName, ignoreCase = true)) {
                TableRow(
                    label = "Synonym",
                    value = synonym,
                    stacked = true,
                    isLoading = state.isNamesLoading
                )
            }
            TableRow(
                label = "Molecular Formula",
                value = formulaToSubscriptAnnotatedString(properties.formula)
            )
            TableRow(
                label = "Molecular Weight",
                value = "${properties.molecularWeight.truncateTo(3)} g/mol"
            )
            TableRow(label = "LogP", value = "${properties.logp.truncateTo(3)}")
            TableRow(
                label = "H-Bond Donors",
                value = "${properties.hydrogenBondDonors}"
            )
            TableRow(
                label = "H-Bond Acceptors",
                value = "${properties.hydrogenBondAcceptors}"
            )
            TableRow(label = "Rotatable Bonds", value = "${properties.rotatableBonds}")
        }
    }
}

@Composable
private fun TableRow(
    label: String,
    value: AnnotatedString,
    stacked: Boolean = false,
    isLoading: Boolean = false
) {
    Column {
        if (stacked) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (isLoading) Box(
                    modifier = Modifier
                        .fillMaxWidth(0.7f)
                        .height(20.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .shimmer()
                ) else
                    Text(
                        text = value,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 4.dp)
                    )
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    }
}

@Composable
private fun TableRow(
    label: String,
    value: String,
    stacked: Boolean = false,
    isLoading: Boolean = false
) {
    TableRow(
        label = label,
        value = AnnotatedString(value),
        stacked = stacked,
        isLoading = isLoading
    )
}

fun formulaToSubscriptAnnotatedString(
    formula: String,
    subscriptFontScale: TextUnit = .9.em
): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < formula.length) {
        val char = formula[i]
        if (char.isDigit()) {
            val start = i
            while (i < formula.length && formula[i].isDigit()) i++
            val digits = formula.substring(start, i)
            withStyle(
                SpanStyle(
                    baselineShift = BaselineShift.Subscript,
                    fontSize = subscriptFontScale
                )
            ) {
                append(digits)
            }
        } else {
            append(char)
            i++
        }
    }
}