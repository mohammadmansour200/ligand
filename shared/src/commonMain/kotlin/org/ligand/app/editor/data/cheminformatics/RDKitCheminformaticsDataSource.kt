package org.ligand.app.editor.data.cheminformatics

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.RDKit.Atom
import org.RDKit.Bond
import org.RDKit.Bond.BondType
import org.RDKit.Conformer
import org.RDKit.ConformerException
import org.RDKit.DistanceGeom
import org.RDKit.ForceField
import org.RDKit.Int_Pair
import org.RDKit.Match_Vect
import org.RDKit.PeriodicTable
import org.RDKit.Point3D
import org.RDKit.RDKFuncs
import org.RDKit.ROMol
import org.RDKit.RWMol
import org.RDKit.SDMolSupplier
import org.RDKit.Transform3D
import org.ligand.app.core.domain.ChemistryError
import org.ligand.app.core.domain.DataError
import org.ligand.app.core.domain.Result
import org.ligand.app.editor.data.mappers.toMolecule
import org.ligand.app.editor.data.mappers.toRWMol
import org.ligand.app.editor.domain.BondRotation
import org.ligand.app.editor.domain.ChemicalExportFormat
import org.ligand.app.editor.domain.CheminformaticsDataSource
import org.ligand.app.editor.domain.DrawingPaneConstants.BOND_LENGTH
import org.ligand.app.editor.domain.DrawingPaneConstants.MAX_FORMAL_CHARGE
import org.ligand.app.editor.domain.DrawingPaneConstants.MIN_FORMAL_CHARGE
import org.ligand.app.editor.domain.Molecule
import org.ligand.app.editor.domain.MoleculeProperties
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

class RDKitCheminformaticsDataSource : CheminformaticsDataSource {
    override suspend fun molFileToMolecule(absolutePath: String): Result<List<Molecule>, DataError> =
        withContext(
            Dispatchers.Default
        ) {
            // --- READ .mol FILE ---
            val mol =
                RWMol.MolFromMolFile(absolutePath, true) // Sanitize is set to true
            try {
                // --- CONVERT RDKIT MOLECULE INTO UI MOLECULE ---
                val molecule = mol.toMolecule()
                return@withContext Result.Success(listOf(molecule))
            } catch (e: Exception) {
                println(e.message)
                return@withContext Result.Error(DataError.FileCorrupted)
            } finally {
                // --- CLEANUP ---
                mol.delete()
            }
        }

    override suspend fun sdfFileToMolecule(absolutePath: String): Result<List<Molecule>, DataError> =
        withContext(Dispatchers.Default) {
            val supplier = SDMolSupplier(absolutePath, true) // Sanitize is set to true
            try {
                val molecules = mutableListOf<Molecule>()
                // --- ITERATE MOLECULES FOUND IN SDF FILE ---
                while (!supplier.atEnd()) {
                    var roMol: ROMol? = null
                    var rwMol: RWMol? = null
                    try {
                        roMol = supplier.next() ?: continue
                        rwMol = RWMol(roMol)
                        // --- CONVERT RDKIT MOLECULE INTO UI MOLECULE ---
                        molecules.add(rwMol.toMolecule())
                    } catch (_: Exception) {
                    } finally {
                        rwMol?.delete()
                        roMol?.delete()
                    }
                }
                return@withContext Result.Success(molecules)
            } catch (e: Exception) {
                println(e.message)
                return@withContext Result.Error(DataError.FileCorrupted)
            } finally {
                // --- CLEANUP ---
                supplier.delete()
            }
        }

    override suspend fun generate3DConformer(molecule: Molecule): Result<Molecule, ChemistryError> =
        withContext(Dispatchers.Default) {
            // --- CONVERT UI MOLECULE INTO RDKIT MOLECULE ---
            val rdkitMol: ROMol = molecule.toRWMol(sanitize = true)
            val hydrogenatedRdkitROMol = RDKFuncs.addHs(rdkitMol)
            val embedParams = RDKFuncs.getETKDGv3()

            var matchVect: Match_Vect? = null
            var centroid: Point3D? = null
            var transform: Transform3D? = null
            var point3D: Point3D? = null
            var hydrogenatedRdkitRWMol: RWMol? = null

            try {
                // --- PICK CONFORMER WITH LOWEST ENERGY ---
                val conformerIds =
                    DistanceGeom.EmbedMultipleConfs(hydrogenatedRdkitROMol, 10, embedParams)

                var bestConformerId: Int = -1
                var bestConformerEnergy = Double.POSITIVE_INFINITY

                val hasMMFFParams = ForceField.MMFFHasAllMoleculeParams(hydrogenatedRdkitROMol)
                for (i in 0 until conformerIds.size()) {
                    val confId = conformerIds[i.toInt()]

                    val ff =
                        if (hasMMFFParams) ForceField.MMFFGetMoleculeForceField(
                            hydrogenatedRdkitROMol,
                            "MMFF94s",
                            100.0,
                            confId,
                            true
                        )
                        else
                            ForceField.UFFGetMoleculeForceField(
                                hydrogenatedRdkitROMol,
                                100.0,
                                confId,
                                true
                            )

                    ff.initialize()
                    ff.minimize()

                    val e = ff.calcEnergy()
                    if (e < bestConformerEnergy) {
                        bestConformerEnergy = e
                        bestConformerId = confId
                    }
                }

                // --- COMPUTE GASTEIGER CHARGES ---
                hydrogenatedRdkitROMol.computeGasteigerCharges()

                // --- ALIGN CONFORMER WITH DRAWN 2D STRUCTURE ---
                try {
                    matchVect = Match_Vect()
                    val numHeavyAtoms = rdkitMol.numHeavyAtoms
                    for (i in 0 until numHeavyAtoms) {
                        matchVect.add(Int_Pair(i.toInt(), i.toInt()))
                    }
                    hydrogenatedRdkitROMol.alignMol(rdkitMol, bestConformerId, 0, matchVect)

                    val conf3D = hydrogenatedRdkitROMol.getConformer(bestConformerId)
                    centroid = conf3D.computeCentroid()
                    transform = Transform3D()
                    point3D = Point3D(-centroid.x, -centroid.y, -centroid.z)
                    transform.SetTranslation(point3D)
                    conf3D.transformConformer(transform)
                } catch (_: Exception) {
                }

                // --- CONVERT RDKIT MOLECULE INTO UI MOLECULE ---
                hydrogenatedRdkitRWMol = RWMol(hydrogenatedRdkitROMol)
                val resultMolecule = hydrogenatedRdkitRWMol.toMolecule(
                    includeDepictionMetadata = false,
                    conformerId = bestConformerId
                )
                return@withContext Result.Success(resultMolecule)
            } catch (e: ConformerException) {
                println(e)
                return@withContext Result.Error(
                    ChemistryError.NoConformation
                )
            } catch (e: Exception) {
                println(e)
                return@withContext Result.Error(
                    ChemistryError.SanitizationFailed
                )
            } finally {
                matchVect?.delete()
                transform?.delete()
                centroid?.delete()
                point3D?.delete()
                hydrogenatedRdkitRWMol?.delete()
                hydrogenatedRdkitROMol.delete()
                rdkitMol.delete()
                embedParams.delete()
            }
        }

    override suspend fun calcProperties(molecule: Molecule): Result<MoleculeProperties, ChemistryError> =
        withContext(Dispatchers.Default) {
            // --- CONVERT UI MOLECULE INTO RDKIT MOLECULE ---
            val rdkitMol = molecule.toRWMol(sanitize = true)

            try {
                // --- CALCULATE PROPERTIES ---
                val formula = RDKFuncs.calcMolFormula(rdkitMol)
                val logp = RDKFuncs.calcMolLogP(rdkitMol)
                val hba = RDKFuncs.calcNumHBA(rdkitMol)
                val hbd = RDKFuncs.calcNumHBD(rdkitMol)
                val mwt = RDKFuncs.calcAMW(rdkitMol)
                val rotatable = RDKFuncs.calcNumRotatableBonds(rdkitMol)

                return@withContext Result.Success(
                    MoleculeProperties(
                        iupacName = null,
                        synonym = null,
                        formula = formula,
                        logp = logp,
                        molecularWeight = mwt,
                        hydrogenBondAcceptors = hba,
                        hydrogenBondDonors = hbd,
                        rotatableBonds = rotatable
                    )
                )
            } catch (_: Exception) {
                return@withContext Result.Error(
                    ChemistryError.SanitizationFailed
                )
            } finally {
                // --- CLEANUP ---
                rdkitMol.delete()
            }
        }

    override suspend fun attachBondToAtom(
        molecule: Molecule,
        targetAtomIdx: Long,
        type: BondType,
        dir: Bond.BondDir
    ): Molecule = withContext(Dispatchers.Default) {
        // --- CONVERT UI MOLECULE INTO RDKIT MOLECULE ---
        val rdkitRWMol = molecule.toRWMol()
        val template = ROMol(rdkitRWMol)
        try {
            val targetAtom = rdkitRWMol.getAtomWithIdx(targetAtomIdx)
            val targetAtomIsTerminal = targetAtom.bonds.size() == 1L

            val targetAtomNeighbors = rdkitRWMol.getAtomNeighbors(targetAtom)

            // --- ADD END ATOM IN RDKIT MOLECULE ---
            val endAtomIdx = rdkitRWMol.addAtom(Atom("C"))

            // --- ADD BOND IN RDKIT MOLECULE ---
            rdkitRWMol.addBond(targetAtomIdx, endAtomIdx, type)
            rdkitRWMol.getBondBetweenAtoms(targetAtomIdx, endAtomIdx)?.bondDir = dir

            val conformer = rdkitRWMol.conformer
            val targetAtomPosition = conformer.getAtomPos(targetAtomIdx)
            if (targetAtomIsTerminal) {
                val parentAtomIdx = targetAtomNeighbors[0].idx
                val parentAtom = rdkitRWMol.getAtomWithIdx(parentAtomIdx)
                val parentAtomNeighbors = rdkitRWMol.getAtomNeighbors(parentAtom)

                val parentAtomPosition = conformer.getAtomPos(parentAtomIdx)
                val existingDir = parentAtomPosition.directionVector(targetAtomPosition)

                val zigzagAngleOffset = Math.toRadians(60.0)

                val grandParentIdx = parentAtomNeighbors[0]?.idx
                val rotationSign = if (grandParentIdx != null) {
                    val grandPos = conformer.getAtomPos(grandParentIdx)
                    val prevDir = grandPos.directionVector(parentAtomPosition)
                    val cross = prevDir.crossProduct(existingDir)
                    if (cross.z >= 0) -1.0 else 1.0
                } else {
                    val baseAngle = atan2(existingDir.y, existingDir.x)
                    val angleUp = baseAngle + zigzagAngleOffset
                    val angleDown = baseAngle - zigzagAngleOffset

                    if (sin(angleUp) >= sin(angleDown)) 1.0 else -1.0
                }

                val newAngle =
                    atan2(existingDir.y, existingDir.x) + rotationSign * zigzagAngleOffset
                val newPos = Point3D(
                    targetAtomPosition.x + BOND_LENGTH * cos(newAngle),
                    targetAtomPosition.y + BOND_LENGTH * sin(newAngle),
                    0.0
                )

                conformer.setAtomPos(endAtomIdx, newPos)
            } else {
                rdkitRWMol.generateDepictionMatching2DStructure(template)
            }

            try {
                rdkitRWMol.sanitizeMol()
            } catch (_: Exception) {
            }

            // --- CONVERT RDKIT MOLECULE INTO UI MOLECULE ---
            val molecule = rdkitRWMol.toMolecule()
            return@withContext molecule
        } finally {
            // --- CLEANUP ---
            template.delete()
            rdkitRWMol.delete()
        }
    }

    override suspend fun replaceAtomWithAtom(
        molecule: Molecule,
        targetAtomIdx: Long,
        newAtomSymbol: String,
    ): Molecule = withContext(Dispatchers.Default) {
        // --- CONVERT UI MOLECULE INTO RDKIT MOLECULE ---
        val rdkitRWMol = molecule.toRWMol()

        val periodicTable = PeriodicTable.getTable()
        try {
            val newAtomAtomicNumber = periodicTable.getAtomicNumber(newAtomSymbol)

            // --- EDIT ATOM IN RDKit MOLECULE ---
            rdkitRWMol.getAtomWithIdx(targetAtomIdx).atomicNum = newAtomAtomicNumber

            try {
                rdkitRWMol.sanitizeMol()
            } catch (_: Exception) {
            }

            // --- CONVERT RDKIT MOLECULE INTO UI MOLECULE ---
            val molecule = rdkitRWMol.toMolecule()
            return@withContext molecule
        } finally {
            // --- CLEANUP ---
            rdkitRWMol.delete()
            periodicTable.delete()
        }
    }

    override suspend fun replaceAtomWithTemplate(
        molecule: Molecule,
        targetAtomIdx: Long,
        templateSmiles: String
    ): Molecule = withContext(Dispatchers.Default) {
        val templateMol = RWMol.MolFromSmiles(templateSmiles)
        val rdkitRWMol = molecule.toRWMol()
        val depictionTemplateMol = RWMol(rdkitRWMol)

        try {
            val targetAtom = rdkitRWMol.getAtomWithIdx(targetAtomIdx)

            // --- REPLACE ATOM WITH TEMPLATE: atom has no bonds ---
            if (targetAtom.bonds.size() == 0L) {
                val targetAtomPos = rdkitRWMol.conformer.getAtomPos(targetAtomIdx)

                val molecule = createMoleculeFromSmiles(
                    smiles = templateSmiles,
                    x = targetAtomPos.x,
                    y = targetAtomPos.y
                )
                return@withContext molecule
            }

            // --- INSERT TEMPLATE MOLECULE INTO MAIN MOLECULE ---
            val templateAnchorIdx = rdkitRWMol.numAtoms
            rdkitRWMol.insertMol(templateMol)

            // --- BOND TEMPLATE MOLECULE TO ATOM: atom has multiple existing bonds ---
            if (targetAtom.bonds.size() > 1) {
                rdkitRWMol.addBond(targetAtomIdx, templateAnchorIdx, BondType.SINGLE)
            } else {
                // --- REPLACE ATOM WITH TEMPLATE MOLECULE: terminal atom ---
                val neighborBond = targetAtom.bonds[0]
                val neighborBondOtherAtomIdx = neighborBond.getOtherAtom(targetAtom).idx

                rdkitRWMol.addBond(
                    neighborBondOtherAtomIdx,
                    templateAnchorIdx,
                    neighborBond.bondType
                )
                rdkitRWMol.getBondBetweenAtoms(
                    neighborBondOtherAtomIdx,
                    templateAnchorIdx
                )?.bondDir =
                    neighborBond.bondDir

                rdkitRWMol.removeAtom(targetAtomIdx)
                depictionTemplateMol.removeAtom(targetAtomIdx)
            }

            rdkitRWMol.generateDepictionMatching2DStructure(depictionTemplateMol)
            try {
                rdkitRWMol.sanitizeMol()
            } catch (_: Exception) {
            }

            return@withContext rdkitRWMol.toMolecule()
        } finally {
            templateMol.delete()
            rdkitRWMol.delete()
            depictionTemplateMol.delete()
        }
    }

    override suspend fun fuseTemplateToBond(
        molecule: Molecule,
        targetBondIdx: Long,
        templateSmiles: String
    ): Molecule = withContext(Dispatchers.Default) {
        val templateMol = RWMol.MolFromSmiles(templateSmiles)
        val rdkitRWMol = molecule.toRWMol()
        val depictionTemplateMol = ROMol(rdkitRWMol)

        try {
            // --- TARGET BOND ATOMS ---
            val targetBond = rdkitRWMol.getBondWithIdx(targetBondIdx)
            val targetBeginIdx = targetBond.beginAtomIdx
            val targetEndIdx = targetBond.endAtomIdx

            // --- TEMPLATE BOND ATOMS ---
            val templateBond = templateMol.getBondWithIdx(0L)
            val templateBeginIdx = templateBond.beginAtomIdx
            val templateEndIdx = templateBond.endAtomIdx

            // --- FIND TEMPLATE ATTACHMENT POINTS AND BOND TYPE ---
            var templateBeginNeighborIdx = -1L
            var templateBeginBondType = BondType.SINGLE
            val beginBonds = templateMol.getAtomWithIdx(templateBeginIdx).bonds
            for (i in 0 until beginBonds.size()) {
                val bond = beginBonds[i.toInt()]
                val otherIdx =
                    if (bond.beginAtomIdx == templateBeginIdx) bond.endAtomIdx else bond.beginAtomIdx
                if (otherIdx != templateEndIdx) {
                    templateBeginNeighborIdx = otherIdx
                    templateBeginBondType = bond.bondType
                    break
                }
            }

            var templateEndNeighborIdx = -1L
            var templateEndBondType = BondType.SINGLE
            val endBonds = templateMol.getAtomWithIdx(templateEndIdx).bonds
            for (i in 0 until endBonds.size()) {
                val bond = endBonds[i.toInt()]
                val otherIdx =
                    if (bond.beginAtomIdx == templateEndIdx) bond.endAtomIdx else bond.beginAtomIdx
                if (otherIdx != templateBeginIdx) {
                    templateEndNeighborIdx = otherIdx
                    templateEndBondType = bond.bondType
                    break
                }
            }

            // --- TRUNCATE TEMPLATE ---
            val atomsToRemove = listOf(templateBeginIdx, templateEndIdx).sortedDescending()
            var finalTemplateBeginNeighbor = templateBeginNeighborIdx
            var finalTemplateEndNeighbor = templateEndNeighborIdx

            for (idx in atomsToRemove) {
                if (finalTemplateBeginNeighbor > idx) finalTemplateBeginNeighbor--
                if (finalTemplateEndNeighbor > idx) finalTemplateEndNeighbor--
                templateMol.removeAtom(idx)
            }

            // --- INSERT TEMPLATE ---
            val oldNumAtoms = rdkitRWMol.numAtoms
            rdkitRWMol.insertMol(templateMol)

            // --- FUSE TEMPLATE TO MAIN MOLECULE ---
            val combinedTemplateBeginNeighbor = oldNumAtoms + finalTemplateBeginNeighbor
            rdkitRWMol.addBond(targetBeginIdx, combinedTemplateBeginNeighbor, templateBeginBondType)
            val combinedTemplateEndNeighbor = oldNumAtoms + finalTemplateEndNeighbor
            rdkitRWMol.addBond(targetEndIdx, combinedTemplateEndNeighbor, templateEndBondType)

            rdkitRWMol.generateDepictionMatching2DStructure(depictionTemplateMol)
            try {
                rdkitRWMol.sanitizeMol()
            } catch (_: Exception) {
            }

            return@withContext rdkitRWMol.toMolecule()
        } finally {
            templateMol.delete()
            rdkitRWMol.delete()
            depictionTemplateMol.delete()
        }
    }

    override suspend fun eraseBond(
        molecule: Molecule,
        targetBondIdx: Long,
    ): List<Molecule> = withContext(Dispatchers.Default) {
        val mol = molecule.toRWMol()
        try {
            mol.Kekulize(true, false)

            val bond = mol.getBondWithIdx(targetBondIdx)
            mol.removeBond(bond.beginAtomIdx, bond.endAtomIdx)

            try {
                mol.sanitizeMol()
            } catch (_: Exception) {
            }

            return@withContext mol.splitIntoFragmentMolecules()
        } finally {
            mol.delete()
        }
    }

    override suspend fun eraseAtom(
        molecule: Molecule,
        targetAtomIdx: Long,
    ): List<Molecule> = withContext(Dispatchers.Default) {
        val mol = molecule.toRWMol()
        try {
            mol.Kekulize(true, false)

            mol.removeAtom(targetAtomIdx)

            try {
                mol.sanitizeMol()
            } catch (_: Exception) {
            }

            return@withContext mol.splitIntoFragmentMolecules()
        } finally {
            mol.delete()
        }
    }

    private fun RWMol.splitIntoFragmentMolecules(): List<Molecule> {
        val fragments = RDKFuncs.getMolFrags(this, false)
        val molecules = mutableListOf<Molecule>()
        for (i in 0 until fragments.size()) {
            val fragment = fragments[i.toInt()]
            val writableFragment = RWMol(fragment)
            try {
                molecules.add(writableFragment.toMolecule())
            } finally {
                writableFragment.delete()
                fragment.delete()
            }
        }
        return molecules
    }

    override suspend fun createMoleculeFromSmiles(
        smiles: String,
        x: Double,
        y: Double
    ): Molecule = withContext(Dispatchers.Default) {
        // --- CONVERT SMILES INTO RDKIT MOLECULE ---
        val mol = RWMol.MolFromSmiles(smiles)

        val transform = Transform3D()
        var point3D: Point3D? = null
        try {
            // --- COMPUTE COORDINATES ---
            mol.compute2DCoords()

            val conformer = mol.conformer

            // --- ASSIGN MOLECULE WEDGE/DASHED WEDGE BONDS ---
            mol.WedgeMolBonds(conformer)

            // --- PLACE MOLECULE AT CENTER OF X, Y coordinates ---
            // offsets to place molecule center at target (x, y)
            val centroid = conformer.computeCentroid()
            val deltaX = x - centroid.x
            val deltaY = y - centroid.y

            point3D = Point3D(deltaX, deltaY, 0.0)
            transform.SetTranslation(point3D)
            conformer.transformConformer(transform)

            // --- CONVERT RDKIT MOLECULE INTO UI MOLECULE ---
            return@withContext mol.toMolecule()
        } finally {
            // --- CLEANUP ---
            transform.delete()
            point3D?.delete()
            mol.delete()
        }
    }

    override suspend fun createMoleculeFromAtom(
        symbol: String,
        x: Double,
        y: Double
    ): Molecule = withContext(Dispatchers.Default) {
        // --- CONVERT SMILES INTO RDKIT MOLECULE ---
        val mol = RWMol()

        try {
            val conformer = Conformer()

            // --- ADD ATOM ---
            val atomIdx = mol.addAtom(Atom(symbol))
            conformer.setAtomPos(atomIdx, Point3D(x, y, 0.0))
            conformer.is3D = false
            mol.addConformer(
                conformer, true
            )

            mol.sanitizeMol()

            // --- CONVERT RDKIT MOLECULE INTO UI MOLECULE ---
            return@withContext mol.toMolecule()
        } finally {
            // --- CLEANUP ---
            mol.delete()
        }
    }

    override suspend fun createMoleculeFromEthane(
        bondType: BondType,
        bondDir: Bond.BondDir,
        x: Double,
        y: Double
    ): Molecule = withContext(Dispatchers.Default) {
        val mol = RWMol()
        try {
            val conformer = Conformer()

            // --- ADD FIRST ATOM ---
            val atomIdx1 = mol.addAtom(Atom("C"))
            conformer.setAtomPos(atomIdx1, Point3D(x, y, 0.0))

            // --- ADD SECOND ATOM, OFFSET BY STANDARD C-C BOND LENGTH ---
            val atomIdx2 = mol.addAtom(Atom("C"))
            val secondX = x + BOND_LENGTH
            conformer.setAtomPos(atomIdx2, Point3D(secondX, y, 0.0))

            conformer.is3D = false
            mol.addConformer(conformer, true)

            // --- ADD BOND BETWEEN THE TWO ATOMS ---
            mol.addBond(atomIdx1, atomIdx2, bondType)
            val bond = mol.getBondBetweenAtoms(atomIdx1, atomIdx2)
            bond.bondDir = bondDir

            mol.sanitizeMol()

            // --- CONVERT RDKIT MOLECULE INTO UI MOLECULE ---
            return@withContext mol.toMolecule()
        } finally {
            // --- CLEANUP ---
            mol.delete()
        }
    }

    override suspend fun cycleBondType(
        molecule: Molecule,
        targetBondIdx: Long
    ): Molecule = withContext(Dispatchers.Default) {
        val mol = molecule.toRWMol()
        try {
            val bond = mol.getBondWithIdx(targetBondIdx)
            val nextType = when (bond.bondType) {
                BondType.SINGLE -> BondType.DOUBLE
                BondType.DOUBLE -> BondType.TRIPLE
                else -> BondType.SINGLE
            }
            bond.bondType = nextType

            try {
                mol.sanitizeMol()
            } catch (_: Exception) {
            }

            val molecule = mol.toMolecule()
            return@withContext molecule
        } finally {
            mol.delete()
        }
    }

    override suspend fun setBondType(
        molecule: Molecule,
        targetBondIdx: Long,
        type: BondType,
        dir: Bond.BondDir
    ): Molecule = withContext(Dispatchers.Default) {
        // --- CONVERT UI MOLECULE INTO RDKIT MOLECULE ---
        val mol = molecule.toRWMol()

        try {
            val targetBond = mol.getBondWithIdx(targetBondIdx)

            // --- SET NEW BOND TYPE AND DIRECTION ---
            targetBond.bondType = type

            val targetBondDir =
                mol.getBondBetweenAtoms(targetBond.beginAtomIdx, targetBond.endAtomIdx)?.bondDir

            // --- FLIP BOND DIRECTION ---
            if (targetBondDir != Bond.BondDir.NONE && targetBondDir == dir) {
                val beginAtomIdx = targetBond.beginAtomIdx
                val endAtomIdx = targetBond.endAtomIdx

                mol.removeBond(beginAtomIdx, endAtomIdx)

                mol.addBond(endAtomIdx, beginAtomIdx, type)
                mol.getBondBetweenAtoms(endAtomIdx, beginAtomIdx)?.bondDir = dir
            } else {
                // --- SET BOND DIRECTION ---
                mol.getBondBetweenAtoms(targetBond.beginAtomIdx, targetBond.endAtomIdx)?.bondDir =
                    dir
            }

            try {
                mol.sanitizeMol()
            } catch (_: Exception) {
            }

            // --- CONVERT RDKIT MOLECULE INTO UI MOLECULE ---
            val molecule = mol.toMolecule()
            return@withContext molecule
        } finally {
            // --- CLEANUP ---
            mol.delete()
        }
    }

    override suspend fun attachAtomToAtomAtAngle(
        molecule: Molecule,
        targetAtomIdx: Long,
        newAtomSymbol: String,
        type: BondType,
        dir: Bond.BondDir,
        angleRadians: Double
    ): Molecule = withContext(Dispatchers.Default) {
        val rdkitRWMol = molecule.toRWMol()
        try {
            val endAtomIdx = rdkitRWMol.addAtom(Atom(newAtomSymbol))
            rdkitRWMol.addBond(targetAtomIdx, endAtomIdx, type)
            rdkitRWMol.getBondBetweenAtoms(targetAtomIdx, endAtomIdx)?.bondDir = dir

            val conformer = rdkitRWMol.conformer
            val targetAtomPosition = conformer.getAtomPos(targetAtomIdx)
            val newPos = Point3D(
                targetAtomPosition.x + BOND_LENGTH * cos(angleRadians),
                targetAtomPosition.y + BOND_LENGTH * sin(angleRadians),
                0.0
            )
            conformer.setAtomPos(endAtomIdx, newPos)

            try {
                rdkitRWMol.sanitizeMol()
            } catch (_: Exception) {
            }
            return@withContext rdkitRWMol.toMolecule()
        } finally {
            rdkitRWMol.delete()
        }
    }

    override suspend fun bondSameMoleculeAtoms(
        molecule: Molecule,
        atomIdxA: Long,
        atomIdxB: Long,
        type: BondType,
        dir: Bond.BondDir
    ): Molecule = withContext(Dispatchers.Default) {
        val mol = molecule.toRWMol()
        try {
            if (mol.getBondBetweenAtoms(atomIdxA, atomIdxB) == null) {
                mol.addBond(atomIdxA, atomIdxB, type)
                mol.getBondBetweenAtoms(atomIdxA, atomIdxB)?.bondDir = dir
            }
            try {
                mol.sanitizeMol()
            } catch (_: Exception) {
            }
            return@withContext mol.toMolecule()
        } finally {
            mol.delete()
        }
    }

    override suspend fun bondDifferentMoleculesAtoms(
        moleculeA: Molecule,
        atomIdxA: Long,
        moleculeB: Molecule,
        atomIdxB: Long,
        type: BondType,
        dir: Bond.BondDir
    ): Molecule = withContext(Dispatchers.Default) {
        val rwMolA = moleculeA.toRWMol()
        val rwMolB = moleculeB.toRWMol()
        try {
            val offset = rwMolA.numAtoms
            rwMolA.insertMol(rwMolB)
            rwMolA.addBond(atomIdxA, offset + atomIdxB, type)
            rwMolA.getBondBetweenAtoms(atomIdxA, offset + atomIdxB)?.bondDir = dir
            try {
                rwMolA.sanitizeMol()
            } catch (_: Exception) {
            }
            return@withContext rwMolA.toMolecule()
        } finally {
            rwMolA.delete()
            rwMolB.delete()
        }
    }

    override suspend fun buildChainFromAtom(
        molecule: Molecule,
        pivotAtomIdx: Long,
        atomCount: Int,
        angleRadians: Double
    ): Molecule = withContext(Dispatchers.Default) {
        val mol = molecule.toRWMol()
        try {
            val conformer = mol.conformer

            var previousAtomIdx = pivotAtomIdx

            val pivotAtomPos = conformer.getAtomPos(pivotAtomIdx)
            var previousX = pivotAtomPos.x
            var previousY = pivotAtomPos.y

            var sign = 1.0
            val halfAngle = Math.toRadians(30.0)

            repeat(atomCount) {
                val stepAngle = angleRadians + sign * halfAngle
                val newAtomIdx = mol.addAtom(Atom("C"))
                mol.addBond(previousAtomIdx, newAtomIdx, BondType.SINGLE)

                val newX = previousX + BOND_LENGTH * cos(stepAngle)
                val newY = previousY + BOND_LENGTH * sin(stepAngle)
                conformer.setAtomPos(newAtomIdx, Point3D(newX, newY, 0.0))

                previousAtomIdx = newAtomIdx
                previousX = newX
                previousY = newY
                sign = -sign
            }

            try {
                mol.sanitizeMol()
            } catch (_: Exception) {
            }
            return@withContext mol.toMolecule()
        } finally {
            mol.delete()
        }
    }

    override suspend fun buildChainFromPoint(
        x: Double,
        y: Double,
        atomCount: Int,
        angleRadians: Double
    ): Molecule = withContext(Dispatchers.Default) {
        val mol = RWMol()
        try {
            val conformer = Conformer()
            val firstAtomIdx = mol.addAtom(Atom("C"))
            var previousPos = Point3D(x, y, 0.0)
            conformer.setAtomPos(firstAtomIdx, previousPos)

            var previousAtomIdx = firstAtomIdx
            var sign = 1.0
            val halfAngle = Math.toRadians(30.0)

            repeat(atomCount) {
                val stepAngle = angleRadians + sign * halfAngle
                val newAtomIdx = mol.addAtom(Atom("C"))
                mol.addBond(previousAtomIdx, newAtomIdx, BondType.SINGLE)

                val newPos = Point3D(
                    previousPos.x + BOND_LENGTH * cos(stepAngle),
                    previousPos.y + BOND_LENGTH * sin(stepAngle),
                    0.0
                )
                conformer.setAtomPos(newAtomIdx, newPos)

                previousAtomIdx = newAtomIdx
                previousPos = newPos
                sign = -sign
            }

            conformer.is3D = false
            mol.addConformer(conformer, true)
            mol.sanitizeMol()

            return@withContext mol.toMolecule()
        } finally {
            mol.delete()
        }
    }

    override suspend fun changeFormalCharge(
        molecule: Molecule,
        targetAtomIdx: Long,
        delta: Int
    ): Molecule = withContext(Dispatchers.Default) {
        // --- CONVERT UI MOLECULE INTO RDKIT MOLECULE ---
        val mol = molecule.toRWMol()

        try {
            val atom = mol.getAtomWithIdx(targetAtomIdx)

            // --- SET NEW FORMAL CHARGE ---
            val newCharge = (atom.formalCharge + delta)
                .coerceIn(MIN_FORMAL_CHARGE, MAX_FORMAL_CHARGE)
            atom.formalCharge = newCharge

            try {
                mol.sanitizeMol()
            } catch (_: Exception) {
            }

            // --- CONVERT RDKIT MOLECULE INTO UI MOLECULE ---
            val molecule = mol.toMolecule()
            return@withContext molecule
        } finally {
            // --- CLEANUP ---
            mol.delete()
        }
    }

    override suspend fun getInchiKey(molecule: Molecule): Result<String, ChemistryError> =
        withContext(Dispatchers.Default) {
            // --- CONVERT UI MOLECULE INTO RDKIT MOLECULE ---
            val mol = molecule.toRWMol(sanitize = true)

            try {
                val inchiKey = RDKFuncs.MolToInchiKey(mol)
                return@withContext Result.Success(inchiKey)
            } catch (_: Exception) {
                return@withContext Result.Error(ChemistryError.SanitizationFailed)
            } finally {
                // --- CLEANUP ---
                mol.delete()
            }
        }

    override suspend fun convertMolecule(
        molecule: Molecule,
        format: ChemicalExportFormat
    ): Result<String, DataError> = withContext(Dispatchers.Default) {
        // --- CONVERT UI MOLECULE INTO RDKIT MOLECULE ---
        val mol = molecule.toRWMol(sanitize = true)

        try {
            // --- CONVERT ---
            val output = when (format) {
                ChemicalExportFormat.MOL -> RDKFuncs.MolToMolBlock(mol)

                ChemicalExportFormat.SDF -> RDKFuncs.MolToMolBlock(mol).trimEnd() + "\n$$$$\n"

                ChemicalExportFormat.PDB -> RDKFuncs.MolToPDBBlock(mol)

                ChemicalExportFormat.XYZ -> RDKFuncs.MolToXYZBlock(mol)
            }

            if (output.isNullOrBlank()) {
                Result.Error(DataError.ExportFailed(null))
            } else {
                Result.Success(output)
            }
        } catch (e: Exception) {
            Result.Error(DataError.ExportFailed(e.stackTraceToString()))
        } finally {
            // --- CLEANUP ---
            mol.delete()
        }
    }

    override suspend fun startBondRotation(
        molecule: Molecule,
        bondIdx: Long,
    ): Result<BondRotation, ChemistryError> = withContext(Dispatchers.Default) {
        val mol = molecule.toRWMol(sanitize = true)
        try {
            val bond = mol.getBondWithIdx(bondIdx)
            val beginAtom = bond.beginAtom
            val endAtom = bond.endAtom

            // --- PREVENT NON-ROTATABLE BONDS ---
            // Non-single bonds
            if (bond.bondType != BondType.SINGLE) {
                return@withContext Result.Error(ChemistryError.NonSingleBondNotRotatable)
            }

            // Ring bonds
            if (mol.ringInfo.numBondRings(bond.idx) > 0L) {
                return@withContext Result.Error(ChemistryError.RingBondNotRotatable)
            }

            // Terminal bonds (C-H, C-F, etc.) where rotating moves nothing
            if (beginAtom.degree <= 1L || endAtom.degree <= 1L) {
                return@withContext Result.Error(ChemistryError.TerminalBondNotRotatable)
            }

            // Amide C-N bonds (C(=O)-N, C(=S)-N) locked by resonance
            val carbonIdx: Long? = when {
                beginAtom.atomicNum == 6 && endAtom.atomicNum == 7 -> beginAtom.idx
                beginAtom.atomicNum == 7 && endAtom.atomicNum == 6 -> endAtom.idx
                else -> null
            }
            if (carbonIdx != null) {
                for (i in 0 until mol.numBonds) {
                    val b = mol.getBondWithIdx(i)
                    if (b.bondType != BondType.DOUBLE) continue

                    val a1 = b.beginAtom
                    val a2 = b.endAtom
                    val other = when (carbonIdx) {
                        a1.idx -> a2
                        a2.idx -> a1
                        else -> continue
                    }
                    if (other.atomicNum == 8 || other.atomicNum == 16) {
                        return@withContext Result.Error(ChemistryError.AmideBondNotRotatable)
                    }
                }
            }

            // --- SET BOND ROTATION INITIAL VALUES --
            val conformer = mol.conformer
            val dihedralMatch = findNearestDihedralNeighbors(
                mol = mol,
                conformer = conformer,
                beginAtom = beginAtom,
                endAtom = endAtom
            ) ?: return@withContext Result.Error(ChemistryError.TerminalBondNotRotatable)

            val rotatingAtomIndices = findRotatingAtomIndices(
                mol = mol,
                anchorIdx = endAtom.idx.toInt(),
                pivotIdx = beginAtom.idx.toInt(),
            )

            val rotation = BondRotation(
                bondIdx = bondIdx,
                beginAtomNeighborIdx = dihedralMatch.beginAtomNeighborIdx,
                endAtomNeighborIdx = dihedralMatch.endAtomNeighborIdx,
                selectedRotatingAtomIdx = beginAtom.idx,
                angleDegrees = dihedralMatch.angleDegrees,
                rotatingAtomIndices = rotatingAtomIndices,
                isDragging = false
            )

            Result.Success(rotation)
        } finally {
            mol.delete()
        }
    }

    private data class DihedralMatch(
        val beginAtomNeighborIdx: Long,
        val endAtomNeighborIdx: Long,
        val angleDegrees: Double,
    )

    private fun findNearestDihedralNeighbors(
        mol: RWMol,
        conformer: Conformer,
        beginAtom: Atom,
        endAtom: Atom,
    ): DihedralMatch? {
        val beginNeighbors = mol.getAtomNeighbors(beginAtom)
        val endNeighbors = mol.getAtomNeighbors(endAtom)

        val beginNeighbor =
            if (beginNeighbors[0].idx == endAtom.idx) beginNeighbors[1] else beginNeighbors[0]

        var bestMatch: DihedralMatch? = null
        var bestAngle = Double.POSITIVE_INFINITY
        for (j in 0 until endNeighbors.size().toInt()) {
            val endNeighbor = endNeighbors[j]

            if (endNeighbor.idx == beginAtom.idx) continue
            val angle = abs(
                RDKFuncs.getDihedralDeg(
                    conformer,
                    endNeighbor.idx,
                    endAtom.idx,
                    beginAtom.idx,
                    beginNeighbor.idx,
                )
            )

            if (angle < bestAngle) {
                bestAngle = angle
                bestMatch = DihedralMatch(
                    beginAtomNeighborIdx = beginNeighbor.idx,
                    endAtomNeighborIdx = endNeighbor.idx,
                    angleDegrees = angle,
                )
            }
        }

        return bestMatch
    }

    private fun findRotatingAtomIndices(
        mol: RWMol,
        anchorIdx: Int,
        pivotIdx: Int,
    ): IntArray {
        val numAtoms = mol.numAtoms.toInt()

        val adjacency = Array(numAtoms) { mutableListOf<Int>() }
        for (i in 0 until mol.numBonds) {
            val b = mol.bonds[i.toInt()]

            val u = b.beginAtomIdx.toInt()
            val v = b.endAtomIdx.toInt()
            adjacency[u].add(v)
            adjacency[v].add(u)
        }

        val visited = BooleanArray(numAtoms)
        val queue = ArrayDeque<Int>()
        val result = ArrayList<Int>()

        visited[anchorIdx] = true
        visited[pivotIdx] = true
        queue.add(pivotIdx)

        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            for (neighbor in adjacency[current]) {
                if (!visited[neighbor]) {
                    visited[neighbor] = true
                    queue.add(neighbor)
                    result.add(neighbor)
                }
            }
        }

        return result.toIntArray()
    }

    override suspend fun getSmiles(molecule: Molecule): Result<String, ChemistryError> =
        withContext(Dispatchers.Default) {
            val mol = molecule.toRWMol(sanitize = true)
            try {
                Result.Success(RDKFuncs.MolToSmiles(mol))
            } catch (_: Exception) {
                Result.Error(ChemistryError.SanitizationFailed)
            } finally {
                mol.delete()
            }
        }
}