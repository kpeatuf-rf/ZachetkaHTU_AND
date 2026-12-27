package ru.ktuniver.zachetka

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class CourseInfo(val id: String, val name: String, val total: String)

data class TaskItem(
    val course: String,
    val title: String,
    val url: String,
    val deadline: String,
    val statusCode: String,
    val gradeVal: String,
    val gradedTs: Long,
    val statusHtml: String
)

class StorageManager(context: Context) {
    private val prefs = context.getSharedPreferences("zachetka_prefs", Context.MODE_PRIVATE)

    var moodleUrl: String
        get() = prefs.getString("moodle_url", "https://lms.ktuniver.ru") ?: "https://lms.ktuniver.ru"
        set(value) = prefs.edit().putString("moodle_url", value.trimEnd('/')).apply()

    var username: String
        get() = prefs.getString("username", "") ?: ""
        set(value) = prefs.edit().putString("username", value).apply()

    var password: String
        get() = prefs.getString("password", "") ?: ""
        set(value) = prefs.edit().putString("password", value).apply()

    var syncIntervalHours: Long
        get() = prefs.getLong("sync_interval", 3L)
        set(value) = prefs.edit().putLong("sync_interval", value).apply()

    var lastSyncTime: String
        get() = prefs.getString("last_sync", "никогда") ?: "никогда"
        set(value) = prefs.edit().putString("last_sync", value).apply()

    fun saveSnapshot(courses: List<CourseInfo>, tasks: List<TaskItem>) {
        val root = JSONObject()
        val cArr = JSONArray()
        for (c in courses) {
            cArr.put(JSONObject().apply {
                put("id", c.id)
                put("name", c.name)
                put("total", c.total)
            })
        }
        val tArr = JSONArray()
        for (t in tasks) {
            tArr.put(JSONObject().apply {
                put("course", t.course)
                put("title", t.title)
                put("url", t.url)
                put("deadline", t.deadline)
                put("statusCode", t.statusCode)
                put("gradeVal", t.gradeVal)
                put("gradedTs", t.gradedTs)
                put("statusHtml", t.statusHtml)
            })
        }
        root.put("courses", cArr)
        root.put("tasks", tArr)
        prefs.edit().putString("db_json", root.toString()).apply()
    }

    fun loadSnapshot(): Pair<List<CourseInfo>, List<TaskItem>> {
        val raw = prefs.getString("db_json", null) ?: return Pair(emptyList(), emptyList())
        return try {
            val root = JSONObject(raw)
            val cList = mutableListOf<CourseInfo>()
            val cArr = root.optJSONArray("courses") ?: JSONArray()
            for (i in 0 until cArr.length()) {
                val o = cArr.getJSONObject(i)
                cList.add(CourseInfo(o.optString("id"), o.optString("name"), o.optString("total")))
            }
            val tList = mutableListOf<TaskItem>()
            val tArr = root.optJSONArray("tasks") ?: JSONArray()
            for (i in 0 until tArr.length()) {
                val o = tArr.getJSONObject(i)
                tList.add(
                    TaskItem(
                        o.optString("course"),
                        o.optString("title"),
                        o.optString("url"),
                        o.optString("deadline"),
                        o.optString("statusCode"),
                        o.optString("gradeVal"),
                        o.optLong("gradedTs", 0L),
                        o.optString("statusHtml")
                    )
                )
            }
            Pair(cList, tList)
        } catch (e: Exception) {
            Pair(emptyList(), emptyList())
        }
    }

    fun clearCache() {
        prefs.edit().remove("db_json").remove("last_sync").apply()
    }
}
