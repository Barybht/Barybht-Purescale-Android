package com.example.data

import android.content.Context
import android.util.Log
import com.example.dsp.ModelCategory
import com.example.dsp.ModelSpec
import org.json.JSONObject

object ModelRegistry {

    fun loadModels(context: Context): List<ModelSpec> {
        return try {
            val raw = context.assets.open("models/models.json").bufferedReader().use { it.readText() }
            val root = JSONObject(raw)
            val arr = root.getJSONArray("models")
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val networkScale = obj.getInt("networkScale")
                    val scalesArray = obj.optJSONArray("supportedScales")
                    val supportedScales = if (scalesArray != null && scalesArray.length() > 0) {
                        buildList {
                            for (j in 0 until scalesArray.length()) {
                                val s = scalesArray.optInt(j, -1)
                                if (s in 1..4 && s !in this) add(s)
                            }
                        }.sorted().ifEmpty {
                            if (networkScale in 1..4) listOf(networkScale) else listOf(1, 2, 3, 4)
                        }
                    } else {
                        if (networkScale in 1..4) listOf(networkScale) else listOf(1, 2, 3, 4)
                    }
                    add(
                        ModelSpec(
                            id = obj.getString("id"),
                            category = ModelCategory.fromKey(obj.getString("category")),
                            name = obj.getString("name"),
                            description = obj.getString("description"),
                            speedBadge = obj.getString("speedBadge"),
                            sizeMb = obj.getDouble("sizeMb").toFloat(),
                            bundled = obj.getBoolean("bundled"),
                            networkScale = networkScale,
                            prePadding = obj.getInt("prePadding"),
                            tileAlignment = obj.getInt("tileAlignment"),
                            weightClass = obj.getString("weightClass"),
                            relativeTime = obj.getDouble("relativeTime").toFloat(),
                            author = obj.getString("author"),
                            license = obj.getString("license"),
                            nonCommercial = obj.getBoolean("nonCommercial"),
                            paramUrl = obj.optString("paramUrl", ""),
                            binUrl = obj.optString("binUrl", ""),
                            supportedScales = supportedScales
                        )
                    )
                }
            }.sortedWith(
                compareBy { model ->
                    when (model.networkScale) {
                        2 -> 0
                        3 -> 1
                        4 -> 2
                        1 -> 3
                        else -> 4
                    }
                }
            )
        } catch (e: Exception) {
            Log.w("ModelRegistry", "Failed to load models.json", e)
            emptyList()
        }
    }
}
