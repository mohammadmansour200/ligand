package org.ligand.app.editor.data.network

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ligand.app.core.data.safeCall
import org.ligand.app.core.domain.NetworkError
import org.ligand.app.core.domain.Result
import org.ligand.app.editor.data.dto.OpenclaturaDto
import org.ligand.app.editor.domain.OpenclaturaDataSource

class KtorOpenclaturaDataSource(
    private val httpClient: HttpClient
) : OpenclaturaDataSource {
    override suspend fun getIupacName(smiles: String): Result<String, NetworkError> =
        withContext(Dispatchers.IO) {
            when (val response = safeCall<OpenclaturaDto> {
                httpClient.get("https://openclatura.org/name") {
                    parameter("smiles", smiles)
                    parameter("format", "json")
                    parameter("verify", "0")
                }
            }) {
                is Result.Error -> response
                is Result.Success -> {
                    val name = response.data.name?.takeIf { response.data.ok && it.isNotBlank() }
                    if (name != null) {
                        Result.Success(name)
                    } else {
                        Result.Error(NetworkError.Serialization)
                    }
                }
            }
        }
}