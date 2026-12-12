package com.pebbletvremote

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Tv(val id: String, val name: String, val host: String, val paired: Boolean = false)

/** The saved TVs, in the order the watch lists them. */
object TvStore {
    fun load(context: Context): List<Tv> {
        val array = JSONArray(prefs(context).getString("tvs", "[]"))
        return (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            Tv(o.getString("id"), o.getString("name"), o.getString("host"), o.optBoolean("paired"))
        }
    }

    fun save(context: Context, tvs: List<Tv>) {
        val array = JSONArray()
        tvs.forEach {
            array.put(JSONObject().put("id", it.id).put("name", it.name).put("host", it.host).put("paired", it.paired))
        }
        prefs(context).edit().putString("tvs", array.toString()).apply()
    }

    fun update(context: Context, tv: Tv) = save(context, load(context).map { if (it.id == tv.id) tv else it })

    private fun prefs(context: Context) = context.getSharedPreferences("tvs", Context.MODE_PRIVATE)
}
