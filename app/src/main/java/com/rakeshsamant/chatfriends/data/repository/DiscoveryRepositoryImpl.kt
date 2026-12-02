package com.rakeshsamant.chatfriends.data.repository

import com.rakeshsamant.chatfriends.data.remote.dto.DiscoveryCardDto
import com.rakeshsamant.chatfriends.core.ui.UiStrings
import com.rakeshsamant.chatfriends.R
import com.rakeshsamant.chatfriends.data.remote.dto.TravelPlanInsertDto
import com.rakeshsamant.chatfriends.data.remote.dto.toDomain
import com.rakeshsamant.chatfriends.domain.model.DiscoveryCard
import com.rakeshsamant.chatfriends.domain.model.DiscoveryPreferences
import com.rakeshsamant.chatfriends.domain.model.Intent
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.functions.Functions
import io.github.jan.supabase.postgrest.Postgrest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import javax.inject.Inject

class DiscoveryRepositoryImpl @Inject constructor(
    private val auth: Auth,
    private val postgrest: Postgrest,
    private val functions: Functions,
) : DiscoveryRepository {

    private fun requireUserId(): String = auth.currentUserOrNull()?.id ?: error(UiStrings.get(R.string.err_not_signed_in))

    override suspend fun updatePresence(lat: Double, lon: Double): DataResult<Unit> = dataResult {
        postgrest.rpc(
            "update_presence",
            buildJsonObject {
                put("lat", lat)
                put("lon", lon)
            },
        )
        Unit
    }

    override suspend fun nearby(prefs: DiscoveryPreferences): DataResult<List<DiscoveryCard>> = dataResult {
        postgrest.rpc(
            "nearby_users",
            buildJsonObject {
                put("radius_m", prefs.radiusMeters)
                put("p_age_min", prefs.ageMin)
                put("p_age_max", prefs.ageMax)
                put("p_langs", buildJsonArray { prefs.preferredLanguages.forEach { add(JsonPrimitive(it)) } })
                put("p_intents", buildJsonArray { prefs.activeIntents.forEach { add(JsonPrimitive(it.name)) } })
            },
        ).decodeList<DiscoveryCardDto>().map { it.toDomain() }
    }

    override suspend fun byDestination(destination: String): DataResult<List<DiscoveryCard>> = dataResult {
        postgrest.rpc("destination_users", buildJsonObject { put("p_destination", destination) })
            .decodeList<DiscoveryCardDto>().map { it.toDomain() }
    }

    override suspend fun shareTravelPlan(
        destinationName: String,
        startDate: String,
        endDate: String,
    ): DataResult<Unit> = dataResult {
        postgrest.from("travel_plans").insert(
            TravelPlanInsertDto(requireUserId(), destinationName, startDate, endDate)
        )
        Unit
    }

    override suspend fun startRandomMatch(intents: List<Intent>): DataResult<String?> = dataResult {
        functions.invokeJson("random-match")["chatId"]
            ?.let { (it as? JsonPrimitive)?.contentOrNull }
    }

    override suspend fun stopRandomMatch(): DataResult<Unit> = dataResult {
        functions.invokeJson("random-match-stop")
        Unit
    }

    override suspend fun startConversation(targetUserId: String): DataResult<String> = dataResult {
        postgrest.rpc("start_conversation", buildJsonObject { put("target", targetUserId) })
            .decodeAs<String>()
    }
}
