package ru.ktuniver.zachetka

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.ktuniver.zachetka.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var storage: StorageManager
    private lateinit var parser: MoodleParser
    private var isSyncing = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
        }

        storage = StorageManager(this)
        parser = MoodleParser(this, storage)
        SyncWorker.schedule(this, storage.syncIntervalHours)

        binding.webView.settings.javaScriptEnabled = true
        binding.webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                if (url.startsWith("http")) {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    return true
                }
                return false
            }
        }

        binding.swipeRefresh.setOnRefreshListener { refreshData() }

        renderHtml(siteOk = false)
        if (storage.username.isBlank() || storage.password.isBlank()) {
            startActivity(Intent(this, SettingsActivity::class.java))
        } else if (intent.getBooleanExtra("demo_mode", false)) {
            enterDemoMode()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("demo_mode", false)) {
            enterDemoMode()
        }
    }

    override fun onResume() {
        super.onResume()
        renderHtml(siteOk = false)
        if (storage.username.isNotBlank() && storage.password.isNotBlank()
            && storage.lastSyncTime == "никогда") {
            refreshData()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        parser.onProgress = null
    }

    private fun renderHtml(siteOk: Boolean) {
        val html = parser.buildDashboardHtml(siteOk)
        binding.webView.loadDataWithBaseURL("file:///android_asset/", html, "text/html", "UTF-8", null)
    }

    private fun refreshData() {
        if (isSyncing) return
        isSyncing = true
        binding.swipeRefresh.isRefreshing = true
        showProgress("Вход в Moodle…")

        lifecycleScope.launch {
            parser.onProgress = { msg ->
                runOnUiThread {
                    if (!isDestroyed && !isFinishing) {
                        try { binding.tvProgress.text = msg } catch (_: Exception) {}
                    }
                }
            }
            val ok = withContext(Dispatchers.IO) { parser.sync() }
            parser.onProgress = null

            if (!isDestroyed && !isFinishing) {
                renderHtml(siteOk = ok)
                binding.swipeRefresh.isRefreshing = false
                hideProgress()
                if (!ok) {
                    val err = parser.lastError ?: "Не удалось обновить данные"
                    Toast.makeText(this@MainActivity, "Ошибка: $err", Toast.LENGTH_LONG).show()
                }
            }
            isSyncing = false
        }
    }

    private fun showProgress(text: String) {
        binding.progressContainer.visibility = View.VISIBLE
        binding.tvProgress.text = text
    }

    private fun hideProgress() {
        binding.progressContainer.visibility = View.GONE
    }

    private fun enterDemoMode() {
        val demoCourses = listOf(
            CourseInfo("demo1", "Инженерная и компьютерная графика", "15,0"),
            CourseInfo("demo2", "Высшая математика", "24,0"),
            CourseInfo("demo3", "История России", "39,0")
        )
        val demoTasks = listOf(
            TaskItem(
                "Инженерная и компьютерная графика", "Практическая работа 1",
                "https://lms.ktuniver.ru/mod/assign/view.php?id=1",
                "суббота, 26 декабря 2026, 13:43", "review", "", 0L,
                "<span class=\"dot yellow\"></span> На проверке"
            ),
            TaskItem(
                "Высшая математика", "Практика 1. Матрицы",
                "https://lms.ktuniver.ru/mod/assign/view.php?id=2",
                "пятница, 30 октября 2026, 00:00", "graded", "5,0 / 5,0",
                System.currentTimeMillis() / 1000L,
                "<span class=\"dot green\"></span> Оценено (5,0 / 5,0)"
            ),
            TaskItem(
                "История России", "ПЗ №8. Период контрреформ конца XIX в.",
                "https://lms.ktuniver.ru/mod/assign/view.php?id=3",
                "—", "todo", "", 0L,
                "<span class=\"dot red\"></span> Не сдано"
            ),
            TaskItem(
                "Инженерная и компьютерная графика", "Практическая работа 4",
                "https://lms.ktuniver.ru/mod/assign/view.php?id=4",
                "суббота, 26 декабря 2026, 13:43", "locked", "", 0L,
                "<span class=\"dot gray\"></span> Не открыто (с 26.12 13:43)"
            )
        )
        storage.saveSnapshot(demoCourses, demoTasks)
        storage.lastSyncTime = "Демо-режим"
        renderHtml(siteOk = true)
        Toast.makeText(this, "Включён демо-режим", Toast.LENGTH_SHORT).show()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main_menu, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_refresh -> {
                refreshData()
                true
            }
            R.id.action_settings -> {
                startActivity(Intent(this, SettingsActivity::class.java))
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }
}