package org.ligand.app.editor.presentation.molecule_pane

import androidx.compose.runtime.Immutable
import org.ligand.app.core.domain.ChemistryError
import org.ligand.app.core.domain.NetworkError
import org.ligand.app.editor.domain.BondRotation
import org.ligand.app.editor.domain.EPMMeshData
import org.ligand.app.editor.domain.Molecule
import org.ligand.app.editor.domain.MoleculeProperties

enum class MoleculeRenderMode {
    BALL_AND_STICK,
    SPACE_FILLING,
    ELECTRON_DISTRIBUTION
}

@Immutable
data class MoleculePaneState(
    val epmMeshData: EPMMeshData? = null,
    val conformer: Molecule? = null,
    val isConformerLoading: Boolean = false,
    val renderMode: MoleculeRenderMode = MoleculeRenderMode.BALL_AND_STICK,
    val properties: MoleculeProperties? = null,
    val isNamesLoading: Boolean = false,
    val conformerError: ChemistryError? = null,
    val propertiesError: ChemistryError? = null,
    val namesError: NetworkError? = null,
    val bondRotation: BondRotation? = null
)
