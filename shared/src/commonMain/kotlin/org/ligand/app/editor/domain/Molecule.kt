package org.ligand.app.editor.domain

enum class LabelOrientation { NORTH, SOUTH, WEST, EAST }
data class Atom(
    val x: Double,
    val y: Double,
    val z: Double,
    val gasteigerCharge: Float?,
    val symbol: String,
    val hydrogenCount: Long,
    val charge: Int,
    val labelOrientation: LabelOrientation,
    val isLabelVisible: Boolean,
    val hasValenceViolation: Boolean
)

enum class BondDir {
    NONE, BEGINWEDGE, BEGINDASH;
}

enum class DoubleBondAlignment {
    CENTERED, POSITIVE, NEGATIVE
}

sealed interface Bond {
    val beginAtomIndex: Long
    val endAtomIndex: Long

    data class Single(
        override val beginAtomIndex: Long,
        override val endAtomIndex: Long,
        val direction: BondDir = BondDir.NONE
    ) : Bond

    data class Double(
        override val beginAtomIndex: Long,
        override val endAtomIndex: Long,
        val alignment: DoubleBondAlignment
    ) : Bond

    data class Triple(
        override val beginAtomIndex: Long,
        override val endAtomIndex: Long
    ) : Bond

    data class Ionic(
        override val beginAtomIndex: Long,
        override val endAtomIndex: Long
    ) : Bond

    data class Hydrogen(
        override val beginAtomIndex: Long,
        override val endAtomIndex: Long
    ) : Bond
}

data class BondRotation(
    val bondIdx: Long,
    val beginAtomNeighborIdx: Long,
    var endAtomNeighborIdx: Long,
    val selectedRotatingAtomIdx: Long,
    val angleDegrees: Double,
    val rotatingAtomIndices: IntArray,
    val isDragging: Boolean
)

data class Molecule(
    val atoms: List<Atom>,
    val bonds: List<Bond>
)

data class MoleculeProperties(
    val formula: String,
    val iupacName: String?,
    val synonym: String?,
    val logp: Double,
    val molecularWeight: Double,
    val hydrogenBondAcceptors: Long,
    val hydrogenBondDonors: Long,
    val rotatableBonds: Long
)
