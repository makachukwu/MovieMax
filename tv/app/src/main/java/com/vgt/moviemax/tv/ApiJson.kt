package com.vgt.moviemax.tv

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import java.lang.reflect.Type

object ApiJson {
    val gson: Gson = GsonBuilder()
        .registerTypeAdapter(Int::class.javaObjectType, FlexibleIntAdapter())
        .create()
}

/**
 * TV series detail responses sometimes send `"duration": ""` instead of a number.
 * Default Gson int parsing throws and breaks the whole details response.
 */
class FlexibleIntAdapter : JsonDeserializer<Int?> {
    override fun deserialize(
        json: JsonElement?,
        typeOfT: Type?,
        context: JsonDeserializationContext?,
    ): Int? {
        if (json == null || json.isJsonNull) return null
        if (!json.isJsonPrimitive) return null
        val primitive = json.asJsonPrimitive
        if (primitive.isNumber) return primitive.asInt
        if (!primitive.isString) return null
        val text = primitive.asString.trim()
        if (text.isEmpty()) return null
        return text.toIntOrNull()
    }
}
