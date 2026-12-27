package ru.ktuniver.zachetka

import android.content.Context
import android.text.Html
import android.util.Log
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

class MoodleParser(private val context: Context, private val storage: StorageManager) {

    var lastError: String? = null
        private set

    var onProgress: ((String) -> Unit)? = null

    private val months = mapOf(
        "января" to 0, "февраля" to 1, "марта" to 2, "апреля" to 3, "мая" to 4, "июня" to 5,
        "июля" to 6, "августа" to 7, "сентября" to 8, "октября" to 9, "ноября" to 10, "декабря" to 11
    )

    private fun buildClient(): OkHttpClient {
        val trustAllCerts = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
        })
        val sslContext = SSLContext.getInstance("SSL")
        sslContext.init(null, trustAllCerts, SecureRandom())

        val cookieStore = HashMap<String, List<Cookie>>()
        val cookieJar = object : CookieJar {
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                val existing = cookieStore[url.host]?.toMutableList() ?: mutableListOf()
                for (c in cookies) {
                    existing.removeAll { it.name == c.name }
                    existing.add(c)
                }
                cookieStore[url.host] = existing
            }
            override fun loadForRequest(url: HttpUrl): List<Cookie> = cookieStore[url.host] ?: emptyList()
        }

        return OkHttpClient.Builder()
            .sslSocketFactory(sslContext.socketFactory, trustAllCerts[0] as X509TrustManager)
            .hostnameVerifier { _, _ -> true }
            .cookieJar(cookieJar)
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    private fun parseRuDate(text: String): Long? {
        val regex = Regex("""(\d{1,2})\s+([а-яё]+)\s+(\d{4}),\s*(\d{1,2}):(\d{2})""", RegexOption.IGNORE_CASE)
        val m = regex.find(text.lowercase(Locale("ru"))) ?: return null
        val (d, monS, y, h, mi) = m.destructured
        val mon = months[monS] ?: return null
        val cal = Calendar.getInstance()
        cal.set(y.toInt(), mon, d.toInt(), h.toInt(), mi.toInt(), 0)
        return cal.timeInMillis / 1000L
    }

    private fun escapeHtml(s: String): String = Html.escapeHtml(s)

    fun sync(): Boolean {
        lastError = null
        val baseUrl = storage.moodleUrl
        val user = storage.username
        val pass = storage.password
        if (user.isBlank() || pass.isBlank()) {
            lastError = "Укажите логин и пароль в настройках"
            return false
        }

        onProgress?.invoke("Вход в Moodle…")
        val client = buildClient()
        val ua = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36"

        try {
            val loginGet = Request.Builder().url("$baseUrl/login/index.php").header("User-Agent", ua).build()
            val r1 = client.newCall(loginGet).execute()
            val html1 = r1.body?.string()
            if (html1.isNullOrEmpty()) {
                lastError = "Сервер Moodle вернул пустой ответ (HTTP ${r1.code})"
                return false
            }
            val soup1 = Jsoup.parse(html1)
            val token = soup1.selectFirst("input[name=logintoken]")?.attr("value") ?: ""

            val formBuilder = FormBody.Builder()
                .add("username", user)
                .add("password", pass)
                .add("anchor", "")
            if (token.isNotEmpty()) formBuilder.add("logintoken", token)

            val loginPost = Request.Builder()
                .url("$baseUrl/login/index.php")
                .header("User-Agent", ua)
                .post(formBuilder.build())
                .build()
            val r2 = client.newCall(loginPost).execute()
            val respUrl = r2.request.url.toString()
            val html2 = r2.body?.string()
            if (html2 == null) {
                lastError = "Пустой ответ сервера при входе"
                return false
            }
            if (html2.contains("loginerrors") || respUrl.contains("login/index.php")) {
                val errSoup = Jsoup.parse(html2)
                val errText = errSoup.selectFirst(".loginerrors, .alert-danger")?.text()?.trim()
                lastError = errText?.takeIf { it.isNotEmpty() } ?: "Неверный логин или пароль"
                return false
            }

            onProgress?.invoke("Получение списка курсов…")
            val courses = mutableListOf<CourseInfo>()
            val itemGrades = mutableMapOf<String, String>()
            val ovHtml = client.newCall(Request.Builder().url("$baseUrl/grade/report/overview/index.php").header("User-Agent", ua).build()).execute().body?.string() ?: ""
            val ovSoup = Jsoup.parse(ovHtml)
            for (row in ovSoup.select("table#overview-grade tbody tr")) {
                val link = row.selectFirst("a[href*=id=]")
                val cols = row.select("td")
                if (link != null && cols.size >= 2) {
                    val m = Regex("""id=(\d+)""").find(link.attr("href"))
                    if (m != null) {
                        courses.add(CourseInfo(m.groupValues[1], link.text().trim(), cols[1].text().trim()))
                    }
                }
            }

            var idx = 0
            for (c in courses) {
                idx++
                onProgress?.invoke("Загрузка оценок: курс $idx из ${courses.size}…")
                Thread.sleep(300)
                val gHtml = client.newCall(Request.Builder().url("$baseUrl/grade/report/user/index.php?id=${c.id}").header("User-Agent", ua).build()).execute().body?.string() ?: ""
                val gSoup = Jsoup.parse(gHtml)
                for (row in gSoup.select("table.user-grade tbody tr")) {
                    val tEl = row.selectFirst(".column-itemname")
                    val gEl = row.selectFirst(".column-grade")
                    if (tEl != null && gEl != null) {
                        val valStr = gEl.text().trim()
                        if (valStr.isNotEmpty() && valStr != "-" && valStr != "—") {
                            val aTag = tEl.selectFirst("a[href*=/mod/]")
                            if (aTag != null) {
                                itemGrades[aTag.attr("href").substringBefore("#")] = valStr
                            }
                            itemGrades["${c.id}:${tEl.text().trim().lowercase(Locale("ru"))}"] = valStr
                        }
                    }
                }
            }

            onProgress?.invoke("Загрузка дедлайнов…")
            val deadlines = mutableMapOf<String, String>()
            val calHtml = client.newCall(Request.Builder().url("$baseUrl/calendar/view.php?view=upcoming").header("User-Agent", ua).build()).execute().body?.string() ?: ""
            val calSoup = Jsoup.parse(calHtml)
            for (card in calSoup.select("[data-type=event]")) {
                val tEl = card.selectFirst("h3.name")
                val dEl = card.selectFirst("a[href*=day=]")
                val link = card.selectFirst("a[href*=/mod/]")
                if (tEl != null && dEl != null) {
                    val dStr = dEl.text().trim()
                    if (link != null) deadlines[link.attr("href").substringBefore("#")] = dStr
                    deadlines[tEl.text().trim().lowercase(Locale("ru"))] = dStr
                }
            }

            val (_, prevTasks) = storage.loadSnapshot()
            val prevMap = prevTasks.associateBy { it.url }
            val newTasks = mutableListOf<TaskItem>()
            val nowSec = System.currentTimeMillis() / 1000L

            // Регулярка для даты: "суббота, 26 декабря 2026, 13:43" (день недели опционален)
            val datePattern = """(?:[А-Яа-яЁё]+,\s*)?\d{1,2}\s+[А-Яа-яЁё]+\s+\d{4},\s*\d{1,2}:\d{2}"""

            idx = 0
            for (c in courses) {
                idx++
                onProgress?.invoke("Курс $idx из ${courses.size}: ${c.name.take(30)}…")
                Thread.sleep(300)
                val cHtml = client.newCall(Request.Builder().url("$baseUrl/course/view.php?id=${c.id}").header("User-Agent", ua).build()).execute().body?.string() ?: ""
                val cSoup = Jsoup.parse(cHtml)
                for (act in cSoup.select("li.activity")) {
                    val link = act.selectFirst("a[href*=/mod/assign/], a[href*=/mod/quiz/]") ?: continue
                    val href = link.attr("href").substringBefore("#")
                    val title = link.text().trim().replace(Regex("""\s+(Задание|Тест|Assignment|Quiz)$"""), "").trim()

                    Thread.sleep(300)
                    val actHtml = client.newCall(Request.Builder().url(href).header("User-Agent", ua).build()).execute().body?.string() ?: ""
                    val actSoup = Jsoup.parse(actHtml)
                    val txt = actSoup.text()

                    val openDt = Regex("""(?:Открывается|Тест открывается):\s*($datePattern)""", RegexOption.IGNORE_CASE)
                        .find(txt)?.let { parseRuDate(it.groupValues[1]) }
                    val dueStr = Regex("""(?:Срок сдачи|Тест закрывается):\s*($datePattern)""", RegexOption.IGNORE_CASE)
                        .find(txt)?.groupValues?.get(1)?.trim() ?: ""

                    var submitted = false
                    var inProgress = false
                    var actGrade = ""
                    var subDt: Long? = null
                    var grdDt: Long? = null

                    if (href.contains("/mod/assign/")) {
                        for (tr in actSoup.select("table.generaltable tr")) {
                            val th = tr.selectFirst("th")?.text()?.trim()?.lowercase(Locale("ru")) ?: continue
                            val td = tr.selectFirst("td")?.text()?.trim() ?: continue
                            when {
                                th.contains("состояние ответа") -> submitted = td.lowercase(Locale("ru")).contains("отправлено")
                                th.contains("последнее изменение") -> subDt = parseRuDate(td)
                                th == "оценка" -> actGrade = td
                                th.contains("оценено в") -> grdDt = parseRuDate(td)
                            }
                        }
                    } else if (href.contains("/mod/quiz/")) {
                        for (tr in actSoup.select("table.quizattemptsummary tbody tr")) {
                            val rTxt = tr.text().lowercase(Locale("ru"))
                            if (rTxt.contains("завершен")) submitted = true
                            if (rTxt.contains("в процессе")) inProgress = true
                        }
                        actGrade = Regex("""(?:Итоговая оценка|Ваша оценка)[^\d]*([\d,\.]+\s*(?:из|/)\s*[\d,\.]+|[\d,\.]+)""").find(txt)?.groupValues?.get(1)?.trim() ?: ""
                    }

                    val grade = itemGrades[href] ?: itemGrades["${c.id}:${title.lowercase(Locale("ru"))}"] ?: actGrade
                    var stCode = "todo"
                    var dot = "red"
                    var stText = "Не сдано"

                    if (openDt != null && openDt > nowSec) {
                        stCode = "locked"
                        dot = "gray"
                        val fmt = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(openDt * 1000L))
                        stText = "Не открыто (с $fmt)"
                    } else if (href.contains("/mod/assign/")) {
                        if (submitted && subDt != null && grdDt != null && subDt > grdDt) {
                            stCode = "review"
                            dot = "yellow"
                            stText = if (grade.isNotEmpty()) "На проверке (пересдача, было: ${escapeHtml(grade)})" else "На проверке (пересдача)"
                        } else if (grade.isNotEmpty()) {
                            stCode = "graded"
                            dot = "green"
                            stText = "Оценено (${escapeHtml(grade)})"
                        } else if (submitted) {
                            stCode = "review"
                            dot = "yellow"
                            stText = "На проверке"
                        }
                    } else {
                        val comp = act.text().lowercase(Locale("ru"))
                        val green = act.select(".badge-success, .text-success, .completion-dropdown .fa-check").isNotEmpty()
                        if (grade.isNotEmpty()) {
                            stCode = "graded"
                            dot = "green"
                            stText = "Оценено (${escapeHtml(grade)})"
                        } else if (submitted || comp.contains("выполнено") || green) {
                            stCode = "review"
                            dot = "yellow"
                            stText = "На проверке"
                        } else if (inProgress) {
                            stCode = "todo"
                            dot = "red"
                            stText = "В процессе"
                        }
                    }

                    val prev = prevMap[href]
                    var gradedTs = 0L
                    if (stCode == "graded") {
                        gradedTs = if (prev != null && prev.statusCode == "graded" && prev.gradeVal == grade) {
                            prev.gradedTs
                        } else {
                            grdDt ?: nowSec
                        }
                    }

                    if (prevMap.isNotEmpty()) {
                        if (prev == null) {
                            NotificationHelper.showNotification(context, "Новое задание: ${c.name}", title, href.hashCode())
                        } else if (stCode == "graded" && (prev.statusCode != "graded" || prev.gradeVal != grade)) {
                            NotificationHelper.showNotification(context, "Новая оценка: ${c.name}", "$title — $grade", href.hashCode())
                        }
                    }

                    val dl = deadlines[href] ?: deadlines[title.lowercase(Locale("ru"))] ?: dueStr.ifEmpty { "—" }
                    newTasks.add(
                        TaskItem(
                            c.name, title, href, dl, stCode, grade, gradedTs,
                            "<span class=\"dot $dot\"></span> $stText"
                        )
                    )
                }
            }

            onProgress?.invoke("Сохранение…")
            storage.saveSnapshot(courses, newTasks)
            storage.lastSyncTime = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date())
            onProgress?.invoke("Готово")
            return true
        } catch (e: Exception) {
            lastError = "${e.javaClass.simpleName}: ${e.message}"
            Log.e("MoodleParser", "sync failed", e)
            return false
        }
    }

    fun buildDashboardHtml(siteOk: Boolean): String {
        val tpl = context.assets.open("template.html").bufferedReader().use { it.readText() }
        val (courses, tasks) = storage.loadSnapshot()
        val nowStr = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date())
        val nowSec = System.currentTimeMillis() / 1000L
        val isDemo = storage.lastSyncTime == "Демо-режим"

        val badge = when {
            isDemo -> "<span class=\"badge\" style=\"background:#e0e7ff;color:#3730a3;\">Демо-режим</span>"
            siteOk -> "<span class=\"badge ok\"><span class=\"dot green\"></span> Moodle в сети</span>"
            else -> "<span class=\"badge err\"><span class=\"dot red\"></span> Кэш (от ${escapeHtml(storage.lastSyncTime)})</span>"
        }

        val cTodo = tasks.count { it.statusCode == "todo" }
        val cRev = tasks.count { it.statusCode == "review" }
        val cGrd = tasks.count { it.statusCode == "graded" }
        val cLock = tasks.count { it.statusCode == "locked" }

        val sorted = tasks.sortedWith(
            compareByDescending<TaskItem> { if (it.statusCode == "graded") 1 else 0 }
                .thenByDescending { it.gradedTs }
        )

        val rowsSb = StringBuilder()
        if (sorted.isEmpty()) {
            rowsSb.append("<tr><td colspan=\"4\">Нет данных. Укажите логин и пароль в настройках (шестерёнка сверху).</td></tr>")
        } else {
            for (t in sorted) {
                var stHtml = t.statusHtml
                if (t.statusCode == "graded" && (nowSec - t.gradedTs) < 86400L) {
                    stHtml += " <span class=\"new-tag\">NEW</span>"
                }
                rowsSb.append("<tr class=\"task-row\" data-status=\"${t.statusCode}\">")
                    .append("<td>${escapeHtml(t.course)}</td>")
                    .append("<td><a href=\"${escapeHtml(t.url)}\" target=\"_blank\">${escapeHtml(t.title)}</a></td>")
                    .append("<td>${escapeHtml(t.deadline)}</td>")
                    .append("<td><span class=\"st ${t.statusCode}\">$stHtml</span></td></tr>")
            }
        }

        val gradesSb = StringBuilder()
        for (c in courses) {
            gradesSb.append("<li><span>${escapeHtml(c.name)}</span><b>${escapeHtml(c.total)}</b></li>")
        }

        val nowDisplay = when {
            isDemo -> "Демо-режим"
            siteOk -> nowStr
            else -> "$nowStr (кэш)"
        }

        return tpl
            .replace("__NOW__", nowDisplay)
            .replace("__STATUS_BADGE__", badge)
            .replace("__COUNT__", tasks.size.toString())
            .replace("__COUNT_TODO__", cTodo.toString())
            .replace("__COUNT_REVIEW__", cRev.toString())
            .replace("__COUNT_GRADED__", cGrd.toString())
            .replace("__COUNT_LOCKED__", cLock.toString())
            .replace("__ROWS__", rowsSb.toString())
            .replace("__GRADES__", gradesSb.toString())
    }
}