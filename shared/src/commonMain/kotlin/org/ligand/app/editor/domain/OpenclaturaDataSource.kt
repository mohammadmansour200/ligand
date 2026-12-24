package org.ligand.app.editor.domain

import org.ligand.app.core.domain.NetworkError
import org.ligand.app.core.domain.Result

interface OpenclaturaDataSource {
    suspend fun getIupacName(smiles: String): Result<String, NetworkError>
}