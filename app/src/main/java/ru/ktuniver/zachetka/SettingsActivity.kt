package ru.ktuniver.zachetka

import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Toast
import android.content.Intent
import android.text.InputType
import androidx.appcompat.app.AppCompatActivity
import ru.ktuniver.zachetka.databinding.ActivitySettingsBinding

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var storage: StorageManager
    private val intervals = listOf(0L, 1L, 3L, 6L)
    private val intervalLabels = listOf("Выключено", "Каждый 1 час", "Каждые 3 часа", "Каждые 6 часов")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        storage = StorageManager(this)
        binding.etUrl.setText(storage.moodleUrl)
        binding.etUsername.setText(storage.username)
        binding.etPassword.setText(storage.password)

        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, intervalLabels)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.spInterval.adapter = adapter
        val idx = intervals.indexOf(storage.syncIntervalHours).coerceAtLeast(0)
        binding.spInterval.setSelection(idx)

		binding.cbShowPassword.setOnCheckedChangeListener { _, isChecked ->
		    val sel = binding.etPassword.selectionEnd
		    binding.etPassword.inputType = if (isChecked) {
		        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
		    } else {
		        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
		    }
		    binding.etPassword.setSelection(sel.coerceAtLeast(0))
		}

        binding.btnSave.setOnClickListener {
            val url = binding.etUrl.text.toString().trim()
            if (url.isNotEmpty()) storage.moodleUrl = url
            storage.username = binding.etUsername.text.toString().trim()
            storage.password = binding.etPassword.text.toString()
            val selectedHours = intervals[binding.spInterval.selectedItemPosition]
            storage.syncIntervalHours = selectedHours

            SyncWorker.schedule(this, selectedHours)
            Toast.makeText(this, "Сохранено", Toast.LENGTH_SHORT).show()
            finish()
        }

        binding.btnClearCache.setOnClickListener {
            storage.clearCache()
            Toast.makeText(this, "Кэш очищен", Toast.LENGTH_SHORT).show()
        }
		binding.btnDemoMode.setOnClickListener {
		    // Вызываем метод в MainActivity через Intent или просто сохраняем флаг
		    val intent = Intent(this, MainActivity::class.java).apply {
		        putExtra("demo_mode", true)
		        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
		    }
		    startActivity(intent)
		    finish()
		}
    }
}
