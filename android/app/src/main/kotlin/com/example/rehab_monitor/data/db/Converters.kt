package com.example.rehab_monitor.data.db

import androidx.room.TypeConverter
import org.json.JSONArray
import org.json.JSONObject
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class Converters {

    // --- ISO 8601 & Timestamp Converters ---

    @TypeConverter
    fun fromTimestamp(value: Long?): Date? = value?.let { Date(it) }

    @TypeConverter
    fun dateToTimestamp(date: Date?): Long? = date?.time

    // --- List<Double> Converters ---

    @TypeConverter
    fun fromDoubleList(list: List<Double>?): String? {
        if (list == null) return null
        val array = JSONArray()
        for (item in list) {
            array.put(item)
        }
        return array.toString()
    }

    @TypeConverter
    fun toDoubleList(jsonStr: String?): List<Double>? {
        if (jsonStr.isNullOrBlank()) return null
        return runCatching {
            val array = JSONArray(jsonStr)
            val result = ArrayList<Double>(array.length())
            for (i in 0 until array.length()) {
                result.add(array.getDouble(i))
            }
            result
        }.getOrNull()
    }

    // --- Map<String, Int> Converters ---

    @TypeConverter
    fun fromRepTargetsMap(map: Map<String, Int>?): String {
        if (map == null) return DEFAULT_REP_TARGETS_JSON
        val json = JSONObject()
        for ((key, value) in map) {
            json.put(key, value)
        }
        return json.toString()
    }

    @TypeConverter
    fun toRepTargetsMap(jsonStr: String?): Map<String, Int> {
        if (jsonStr.isNullOrBlank()) return DEFAULT_REP_TARGETS_MAP
        return runCatching {
            val json = JSONObject(jsonStr)
            val result = mutableMapOf<String, Int>()
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                result[key] = json.getInt(key)
            }
            if (result.isEmpty()) DEFAULT_REP_TARGETS_MAP else result
        }.getOrDefault(DEFAULT_REP_TARGETS_MAP)
    }

    // --- JSON String & Map Utilities ---

    fun jsonToMap(jsonStr: String): Map<String, Any?> {
        val json = JSONObject(jsonStr)
        return jsonObjectToMap(json)
    }

    fun mapToJson(map: Map<String, Any?>): String {
        return JSONObject(map).toString()
    }

    private fun jsonObjectToMap(json: JSONObject): Map<String, Any?> {
        val map = mutableMapOf<String, Any?>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = json.get(key)
            map[key] = when (value) {
                JSONObject.NULL -> null
                is JSONObject -> jsonObjectToMap(value)
                is JSONArray -> jsonArrayToList(value)
                else -> value
            }
        }
        return map
    }

    private fun jsonArrayToList(array: JSONArray): List<Any?> {
        val list = mutableListOf<Any?>()
        for (i in 0 until array.length()) {
            val value = array.get(i)
            list.add(
                when (value) {
                    JSONObject.NULL -> null
                    is JSONObject -> jsonObjectToMap(value)
                    is JSONArray -> jsonArrayToList(value)
                    else -> value
                }
            )
        }
        return list
    }

    companion object {
        const val DEFAULT_REP_TARGETS_JSON = "{\"squat\":10,\"sit_to_stand\":10}"
        val DEFAULT_REP_TARGETS_MAP = mapOf("squat" to 10, "sit_to_stand" to 10)

        private val isoFormatter: SimpleDateFormat
            get() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }

        fun currentIsoUtc(): String = isoFormatter.format(Date())

        fun epochMillisToIso(millis: Long): String {
            return isoFormatter.format(Date(millis))
        }

        fun isoToEpochMillis(isoString: String): Long {
            return runCatching {
                // Support full ISO formats with or without fractions
                val cleanIso = isoString.take(19)
                val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                    isLenient = false
                }
                val pos = ParsePosition(0)
                val parsed = format.parse(cleanIso, pos)
                parsed?.time ?: System.currentTimeMillis()
            }.getOrDefault(System.currentTimeMillis())
        }
    }
}
