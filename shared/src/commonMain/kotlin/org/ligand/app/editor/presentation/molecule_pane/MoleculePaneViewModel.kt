package org.ligand.app.editor.presentation.molecule_pane

import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.erkko68.filament.Engine
import io.github.erkko68.filament.Filament
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.ImageFormat
import io.github.vinceglb.filekit.dialogs.compose.util.encodeToByteArray
import io.github.vinceglb.filekit.dialogs.openFileSaver
import io.github.vinceglb.filekit.write
import io.github.vinceglb.filekit.writeString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ligand.shared.generated.resources.Res
import org.ligand.app.core.domain.DataError
import org.ligand.app.core.domain.NetworkError
import org.ligand.app.core.domain.Result
import org.ligand.app.core.domain.onError
import org.ligand.app.core.domain.onSuccess
import org.ligand.app.editor.domain.Bond
import org.ligand.app.editor.domain.BondRotation
import org.ligand.app.editor.domain.ChemicalExportFormat
import org.ligand.app.editor.domain.CheminformaticsDataSource
import org.ligand.app.editor.domain.ImageExportFormat
import org.ligand.app.editor.domain.Molecule
import org.ligand.app.editor.domain.MoleculeNames
import org.ligand.app.editor.domain.OpenclaturaDataSource
import org.ligand.app.editor.domain.PubchemDataSource
import org.ligand.app.editor.domain.computeEpmMeshData
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.uuid.Uuid

class MoleculePaneViewModel(
    private val cheminformaticsDataSource: CheminformaticsDataSource,
    private val pubchemDataSource: PubchemDataSource,
    private val openclaturaDataSource: OpenclaturaDataSource
) :
    ViewModel() {
    private val _state = MutableStateFlow(MoleculePaneState())
    val state = _state.asStateFlow()

    private val _events = Channel<MoleculePaneEvent>()
    val events = _events.receiveAsFlow()

    private val _filamentResources = MutableStateFlow<FilamentResources>(FilamentResources.Loading)
    val filamentResources = _filamentResources.asStateFlow()

    init {
        initializeFilamentResources()
        observeEpmSurfaceUpdates()
    }

    private fun initializeFilamentResources() {
        viewModelScope.launch {
            try {
                Filament.init()
                val engine = Engine.create(Engine.Backend.DEFAULT)
                val ibl = Res.readBytes("files/lightroom_ibl.ktx")
                val solidColor = Res.readBytes("files/lit_color.filamat")
                val epm = Res.readBytes("files/epm.filamat")
                if (engine != null) {
                    _filamentResources.value = FilamentResources.Ready(engine, ibl, solidColor, epm)
                } else {
                    FilamentResources.Error(message = "Couldn't load Filament backend.")
                }
            } catch (e: Exception) {
                FilamentResources.Error(message = e.stackTraceToString())
            }
        }
    }

    private var previousEpmConformer: Molecule? = null
    private var previousEpmVoxelSize: Float? = null
    private fun observeEpmSurfaceUpdates() {
        viewModelScope.launch {
            _state
                .map { state ->
                    if (state.renderMode != MoleculeRenderMode.ELECTRON_DISTRIBUTION) return@map null
                    val conformer = state.conformer ?: return@map null
                    val isDragging = state.bondRotation?.isDragging == true
                    conformer to isDragging
                }
                .filterNotNull()
                .distinctUntilChanged()
                .collectLatest { (conformer, isDragging) ->
                    val voxelSize = if (isDragging) 0.65f else 0.35f

                    if (
                        conformer == previousEpmConformer &&
                        voxelSize == previousEpmVoxelSize &&
                        _state.value.epmMeshData != null
                    ) {
                        return@collectLatest
                    }

                    val epmData = withContext(Dispatchers.Default) {
                        computeEpmMeshData(
                            atoms = conformer.atoms,
                            voxelSize = voxelSize,
                        )
                    }

                    previousEpmConformer = conformer
                    previousEpmVoxelSize = voxelSize
                    _state.update { it.copy(epmMeshData = epmData) }
                }
        }
    }

    override fun onCleared() {
        (_filamentResources.value as? FilamentResources.Ready)?.engine?.use {
            it.close()
        }
    }

    fun onAction(action: MoleculePaneAction) {
        when (action) {
            is MoleculePaneAction.OnGenerateConformer -> generateConformer(action.molecule)
            is MoleculePaneAction.OnSelectRenderMode -> handleSelectRenderMode(action.renderMode)
            is MoleculePaneAction.OnCalcProperties -> calcProperties(action.molecule)
            is MoleculePaneAction.OnExportImage -> exportImage(action.imageBitmap, action.format)
            is MoleculePaneAction.OnExportChemicalFile -> exportChemicalFile(
                action.molecule,
                action.format
            )

            is MoleculePaneAction.OnTapBond -> handleTapBond(action.bondIdx)
            is MoleculePaneAction.OnRotateBond -> handleRotateBond(
                action.angleDegrees,
                action.isDragging
            )

            is MoleculePaneAction.OnRotatingAtomSelection -> handleRotatingAtomSelection(action.atomIdx)
            is MoleculePaneAction.OnClearBondRotation -> handleClearBondRotation()
        }
    }

    private var previousGenerateConformerMolecule: Molecule? = null
    private var generateConformerJob: Job? = null

    private fun generateConformer(molecule: Molecule?) {
        if (previousGenerateConformerMolecule == molecule) return

        handleClearBondRotation()

        previousGenerateConformerMolecule = molecule
        if (molecule == null) {
            previousEpmConformer = null
            previousEpmVoxelSize = null
            _state.update {
                it.copy(
                    conformer = null,
                    epmMeshData = null,
                    conformerError = null,
                )
            }
            return
        }

        generateConformerJob?.cancel()

        generateConformerJob = viewModelScope.launch {
            _state.update { it.copy(isConformerLoading = true) }

            cheminformaticsDataSource.generate3DConformer(molecule)
                .onSuccess { mol ->
                    _state.update {
                        it.copy(
                            conformer = mol,
                            epmMeshData = null,
                            conformerError = null,
                        )
                    }
                }
                .onError { error ->
                    _state.update {
                        it.copy(conformerError = error)
                    }
                }

            _state.update { it.copy(isConformerLoading = false) }
        }
    }

    private fun handleSelectRenderMode(renderMode: MoleculeRenderMode) {
        _state.update { it.copy(renderMode = renderMode) }
    }

    private var previousCalcPropertiesMolecule: Molecule? = null
    private var moleculeNamesJob: Job? = null

    private fun calcProperties(molecule: Molecule?) {
        if (previousCalcPropertiesMolecule == molecule) return
        previousCalcPropertiesMolecule = molecule

        if (molecule == null) {
            _state.update { it.copy(properties = null, propertiesError = null) }
            return
        }
        viewModelScope.launch {
            _state.update {
                it.copy(
                    isNamesLoading = true,
                    propertiesError = null
                )
            }

            cheminformaticsDataSource.calcProperties(molecule)
                .onSuccess { properties ->
                    _state.update { it.copy(properties = properties, propertiesError = null) }
                    fetchMoleculeNames(molecule)
                }
                .onError { error ->
                    _state.update {
                        it.copy(
                            propertiesError = error,
                            isNamesLoading = false,
                        )
                    }
                }
        }
    }

    private fun fetchMoleculeNames(molecule: Molecule) {
        moleculeNamesJob?.cancel()
        moleculeNamesJob = viewModelScope.launch {
            _state.update { it.copy(isNamesLoading = true, namesError = null) }

            var pubchemNames: MoleculeNames? = null
            var pubchemError: NetworkError? = null

            when (val key = cheminformaticsDataSource.getInchiKey(molecule)) {
                is Result.Success -> when (val result =
                    pubchemDataSource.getMoleculeNames(key.data)) {
                    is Result.Success -> pubchemNames = result.data
                    is Result.Error -> pubchemError = result.error
                }

                is Result.Error -> Unit
            }

            val pubchemIupacName = pubchemNames?.iupacName?.takeIf { it.isNotBlank() }
            if (pubchemIupacName != null) {
                _state.update {
                    it.copy(
                        properties = it.properties?.copy(
                            iupacName = pubchemIupacName,
                            synonym = pubchemNames.synonym
                        ),
                        isNamesLoading = false,
                        namesError = null
                    )
                }
                return@launch
            }

            when (val smiles = cheminformaticsDataSource.getSmiles(molecule)) {
                is Result.Success -> when (val result =
                    openclaturaDataSource.getIupacName(smiles.data)) {
                    is Result.Success -> _state.update {
                        it.copy(
                            properties = it.properties?.copy(
                                iupacName = result.data,
                                synonym = pubchemNames?.synonym
                            ),
                            isNamesLoading = false,
                            namesError = null
                        )
                    }

                    is Result.Error -> _state.update {
                        it.copy(
                            properties = it.properties?.copy(
                                iupacName = null,
                                synonym = pubchemNames?.synonym
                            ),
                            isNamesLoading = false,
                            namesError = result.error
                        )
                    }
                }

                is Result.Error -> _state.update {
                    it.copy(
                        properties = it.properties?.copy(
                            iupacName = null,
                            synonym = pubchemNames?.synonym
                        ),
                        isNamesLoading = false,
                        namesError = pubchemError ?: NetworkError.Unknown
                    )
                }
            }
        }
    }

    private fun exportImage(imageBitmap: ImageBitmap, format: ImageExportFormat) {
        viewModelScope.launch(Dispatchers.Default) {
            try {
                // --- ENCODE BITMAP ---
                val encodeFormat = when (format) {
                    ImageExportFormat.PNG -> ImageFormat.PNG
                    ImageExportFormat.JPG -> ImageFormat.JPEG
                }
                val bytes = imageBitmap.encodeToByteArray(format = encodeFormat)

                /// --- WRITE FILE ---
                val prefix =
                    _state.value.properties?.let {
                        it.synonym ?: it.iupacName?.take(220) ?: it.formula
                    }
                        ?: "molecule"
                val suffix = Uuid.random().toString().take(4)
                val fileName = "${prefix}_$suffix"
                val extension = format.name.lowercase()

                val targetFile = FileKit.openFileSaver(
                    suggestedName = fileName,
                    defaultExtension = extension,
                )

                if (targetFile != null) {
                    targetFile.write(bytes)
                    _events.send(MoleculePaneEvent.ExportSuccess(targetFile))
                }
            } catch (e: Exception) {
                _events.send(MoleculePaneEvent.ExportError(DataError.ExportFailed(e.stackTraceToString())))
                return@launch
            }
        }
    }

    private fun exportChemicalFile(molecule: Molecule, format: ChemicalExportFormat) {
        viewModelScope.launch {
            // --- CONVERT TO SPECIFIED FORMAT ---
            cheminformaticsDataSource.convertMolecule(molecule, format).onSuccess { content ->
                try {
                    /// --- WRITE FILE ---
                    val prefix =
                        _state.value.properties?.let {
                            it.synonym ?: it.iupacName?.take(220) ?: it.formula
                        }
                            ?: "molecule"
                    val suffix = Uuid.random().toString().take(4)
                    val fileName = "${prefix}_$suffix"
                    val extension = format.name.lowercase()

                    val targetFile = FileKit.openFileSaver(
                        suggestedName = fileName,
                        defaultExtension = extension,
                    )

                    if (targetFile != null) {
                        targetFile.writeString(content)
                        _events.send(MoleculePaneEvent.ExportSuccess(targetFile))
                    }
                } catch (e: Exception) {
                    _events.send(MoleculePaneEvent.ExportError(DataError.ExportFailed(e.stackTraceToString())))
                    return@launch
                }
            }.onError { error ->
                _events.send(MoleculePaneEvent.ExportError(error))
            }
        }
    }

    private fun handleTapBond(bondIdx: Long) {
        val currentConformer = _state.value.conformer ?: return
        viewModelScope.launch {
            cheminformaticsDataSource.startBondRotation(currentConformer, bondIdx)
                .onSuccess { rotation ->
                    _state.update {
                        it.copy(
                            bondRotation = rotation,
                        )
                    }
                }
                .onError { error ->
                    _events.send(MoleculePaneEvent.RotateBondError(error))
                }
        }
    }

    private fun handleRotateBond(angleDegrees: Double, isDragging: Boolean = true) {
        val currentRotation = _state.value.bondRotation ?: return
        val currentConformer = _state.value.conformer ?: return
        val updatedConformer = rotateBond(
            molecule = currentConformer,
            rotation = currentRotation,
            targetAngleDegrees = angleDegrees,
        )

        _state.update {
            it.copy(
                conformer = updatedConformer,
                bondRotation = currentRotation.copy(
                    angleDegrees = angleDegrees,
                    isDragging = isDragging
                ),
            )
        }
    }

    private fun handleRotatingAtomSelection(atomIdx: Long) {
        val currentRotation = _state.value.bondRotation ?: return
        if (currentRotation.selectedRotatingAtomIdx == atomIdx) return

        val currentConformer = _state.value.conformer ?: return
        val bond = currentConformer.bonds[currentRotation.bondIdx.toInt()]

        _state.update {
            it.copy(
                bondRotation = flipBondRotationSide(
                    rotation = currentRotation,
                    totalAtomCount = currentConformer.atoms.size,
                    bond = bond,
                )
            )
        }
    }

    private fun handleClearBondRotation() {
        _state.update { it.copy(bondRotation = null) }
    }

    private fun rotateBond(
        molecule: Molecule,
        rotation: BondRotation,
        targetAngleDegrees: Double,
    ): Molecule {
        val deltaDeg = (targetAngleDegrees - rotation.angleDegrees)
        if (deltaDeg == 0.0) return molecule

        val bond = molecule.bonds[rotation.bondIdx.toInt()]
        val isBeginTwisting = rotation.selectedRotatingAtomIdx == bond.beginAtomIndex

        val anchorAtom =
            molecule.atoms[(if (isBeginTwisting) bond.endAtomIndex else bond.beginAtomIndex).toInt()]
        val pivotAtom =
            molecule.atoms[(if (isBeginTwisting) bond.beginAtomIndex else bond.endAtomIndex).toInt()]

        val ox = anchorAtom.x
        val oy = anchorAtom.y
        val oz = anchorAtom.z

        // Unit rotation axis (anchor -> pivot)
        var ax = pivotAtom.x - ox
        var ay = pivotAtom.y - oy
        var az = pivotAtom.z - oz
        val invLen = 1.0 / sqrt(ax * ax + ay * ay + az * az)
        ax *= invLen
        ay *= invLen
        az *= invLen

        val deltaRad = deltaDeg * (PI / 180.0)
        val cosTheta = cos(deltaRad)
        val sinTheta = sin(deltaRad)
        val oneMinusCos = 1.0 - cosTheta

        val updatedAtoms = molecule.atoms.toMutableList()
        for (idx in rotation.rotatingAtomIndices) {
            val atom = updatedAtoms[idx]
            val vx = atom.x - ox
            val vy = atom.y - oy
            val vz = atom.z - oz

            // Rodrigues' rotation
            val dot = ax * vx + ay * vy + az * vz
            val cx = ay * vz - az * vy
            val cy = az * vx - ax * vz
            val cz = ax * vy - ay * vx

            val scale = dot * oneMinusCos
            updatedAtoms[idx] = atom.copy(
                x = ox + vx * cosTheta + cx * sinTheta + ax * scale,
                y = oy + vy * cosTheta + cy * sinTheta + ay * scale,
                z = oz + vz * cosTheta + cz * sinTheta + az * scale,
            )
        }

        return molecule.copy(atoms = updatedAtoms)
    }

    private fun flipBondRotationSide(
        rotation: BondRotation,
        totalAtomCount: Int,
        bond: Bond,
    ): BondRotation {
        val newTwistingIdx = if (rotation.selectedRotatingAtomIdx == bond.beginAtomIndex) {
            bond.endAtomIndex
        } else {
            bond.beginAtomIndex
        }

        val currentSet = BooleanArray(totalAtomCount).apply {
            for (idx in rotation.rotatingAtomIndices) this[idx] = true
            this[bond.beginAtomIndex.toInt()] = true
            this[bond.endAtomIndex.toInt()] = true
        }

        val flippedIndices = IntArray(totalAtomCount - rotation.rotatingAtomIndices.size - 2)
        var cursor = 0
        for (i in 0 until totalAtomCount) {
            if (!currentSet[i]) {
                flippedIndices[cursor++] = i
            }
        }

        return rotation.copy(
            selectedRotatingAtomIdx = newTwistingIdx,
            rotatingAtomIndices = flippedIndices,
        )
    }
}