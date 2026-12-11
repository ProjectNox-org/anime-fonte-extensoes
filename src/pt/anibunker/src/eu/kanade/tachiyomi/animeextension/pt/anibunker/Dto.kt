package eu.kanade.tachiyomi.animeextension.pt.anibunker

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive

@Serializable
class EpisodesRequest(
    private val id: String,
    private val subtitled: String,
    private val currentPG: Int,
    private val vpp: String,
    private val order: String,
)

// number and title may arrive as JSON numbers or strings.
@Serializable
class EpisodeDto(
    val number: JsonPrimitive,
    val title: JsonPrimitive? = null,
)

@Serializable
class PlayerDto(
    val success: Boolean,
    val url: String? = null,
)
