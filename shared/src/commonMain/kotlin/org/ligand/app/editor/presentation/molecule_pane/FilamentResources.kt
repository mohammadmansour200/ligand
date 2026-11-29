package org.ligand.app.editor.presentation.molecule_pane

import io.github.erkko68.filament.Engine

sealed interface FilamentResources {
    object Loading : FilamentResources
    data class Error(val message: String) : FilamentResources
    data class Ready(
        val engine: Engine,
        val iblBytes: ByteArray,
        val solidColorMaterialBytes: ByteArray,
        val epmMaterialBytes: ByteArray
    ) : FilamentResources
}