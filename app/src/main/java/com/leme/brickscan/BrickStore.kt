package com.leme.brickscan

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class BrickItem(
    val id: String,
    val name: String,
    val type: String,
    val category: String,
    val quantity: Int,
    val addedAt: Long,
    val externalUrl: String = ""
)

object BrickStore {
    private const val PREFS = "leme_brickscan_prefs"
    private const val KEY_ITEMS = "items_json"
    private const val KEY_LIGHT_THEME = "light_theme"

    fun isLightTheme(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_LIGHT_THEME, true)

    fun setLightTheme(context: Context, light: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_LIGHT_THEME, light).apply()
    }

    fun loadItems(context: Context): MutableList<BrickItem> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ITEMS, null) ?: return mutableListOf()
        val list = mutableListOf<BrickItem>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    BrickItem(
                        id = obj.getString("id"),
                        name = obj.optString("name", obj.getString("id")),
                        type = obj.optString("type", "part"),
                        category = obj.optString("category", ""),
                        quantity = obj.optInt("qty", 1).coerceAtLeast(1),
                        addedAt = obj.optLong("addedAt", System.currentTimeMillis()),
                        externalUrl = obj.optString("url", "")
                    )
                )
            }
        } catch (_: Exception) {
        }
        list.sortByDescending { it.addedAt }
        return list
    }

    fun saveItems(context: Context, items: List<BrickItem>) {
        val arr = JSONArray()
        for (item in items) {
            val obj = JSONObject()
            obj.put("id", item.id)
            obj.put("name", item.name)
            obj.put("type", item.type)
            obj.put("category", item.category)
            obj.put("qty", item.quantity)
            obj.put("addedAt", item.addedAt)
            obj.put("url", item.externalUrl)
            arr.put(obj)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_ITEMS, arr.toString()).apply()
    }

    fun addOrIncrement(context: Context, newItem: BrickItem): MutableList<BrickItem> {
        val items = loadItems(context)
        val idx = items.indexOfFirst { it.id == newItem.id }
        if (idx >= 0) {
            val cur = items[idx]
            items[idx] = cur.copy(
                quantity = cur.quantity + newItem.quantity,
                addedAt = System.currentTimeMillis()
            )
        } else {
            items.add(0, newItem)
        }
        saveItems(context, items)
        return items
    }

    fun exportBackupJson(context: Context): String {
        val items = loadItems(context)
        val arr = JSONArray()
        for (item in items) {
            val obj = JSONObject()
            obj.put("id", item.id)
            obj.put("name", item.name)
            obj.put("type", item.type)
            obj.put("category", item.category)
            obj.put("qty", item.quantity)
            obj.put("addedAt", item.addedAt)
            obj.put("url", item.externalUrl)
            arr.put(obj)
        }
        val root = JSONObject()
        root.put("app", "BrickScan")
        root.put("version", 1)
        root.put("exportedAt", System.currentTimeMillis())
        root.put("items", arr)
        return root.toString(2)
    }

    fun importBackupJson(context: Context, jsonText: String): Int {
        val root = JSONObject(jsonText.trim())
        val arr = root.getJSONArray("items")
        val current = loadItems(context).associateBy { it.id }.toMutableMap()
        var count = 0
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val id = obj.getString("id")
            current[id] = BrickItem(
                id = id,
                name = obj.optString("name", id),
                type = obj.optString("type", "part"),
                category = obj.optString("category", ""),
                quantity = obj.optInt("qty", 1).coerceAtLeast(1),
                addedAt = obj.optLong("addedAt", System.currentTimeMillis()),
                externalUrl = obj.optString("url", "")
            )
            count++
        }
        val merged = current.values.sortedByDescending { it.addedAt }
        saveItems(context, merged)
        return count
    }

    fun clearAll(context: Context) {
        saveItems(context, emptyList())
    }
}
