package org.ligand.app.editor.data.dto

import kotlinx.serialization.Serializable

@Serializable
data class OpenclaturaDto(
    val ok: Boolean = false,
    val name: String? = null
)