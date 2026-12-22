package com.awg31.proxy

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.awg31.proxy.checker.YouTubeChecker
import com.awg31.proxy.databinding.ActivityMainBinding
import com.awg31.proxy.model.AwgConfig
import com.awg31.proxy.proxy.LocalProxyService
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var currentConfig: AwgConfig? = null
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private val openConfLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            readConfFromUri(uri)
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* optional */ }

    private val serviceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                LocalProxyService.ACTION_LOG -> {
                    intent.getStringExtra(LocalProxyService.EXTRA_MESSAGE)?.let { appendLog(it) }
                }
                LocalProxyService.ACTION_STATE -> {
                    val running = intent.getBooleanExtra(LocalProxyService.EXTRA_RUNNING, false)
                    val port = intent.getIntExtra(LocalProxyService.EXTRA_PORT, LocalProxyService.DEFAULT_PORT)
                    updateProxyUi(running, port)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        binding.btnImportConf.setOnClickListener {
            openConfLauncher.launch(arrayOf("*/*"))
        }

        binding.btnParseConf.setOnClickListener {
            parseAndShowConfig(binding.etConfig.text?.toString().orEmpty())
        }

        binding.btnToggleProxy.setOnClickListener {
            if (LocalProxyService.isServiceRunning) {
                stopProxy()
            } else {
                startProxy()
            }
        }

        binding.btnCheckYoutube.setOnClickListener {
            checkYoutube()
        }

        // Если приложение открыли через .conf файл
        intent?.data?.let { readConfFromUri(it) }

        updateProxyUi(LocalProxyService.isServiceRunning, LocalProxyService.currentPort)
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter().apply {
            addAction(LocalProxyService.ACTION_LOG)
            addAction(LocalProxyService.ACTION_STATE)
        }
        ContextCompat.registerReceiver(this, serviceReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStop() {
        unregisterReceiver(serviceReceiver)
        super.onStop()
    }

    private fun readConfFromUri(uri: Uri) {
        try {
            val content = contentResolver.openInputStream(uri)?.use { stream ->
                BufferedReader(InputStreamReader(stream)).readText()
            }.orEmpty()
            binding.etConfig.setText(content)
            parseAndShowConfig(content)
            appendLog("Импортирован файл: $uri")
        } catch (e: Exception) {
            Toast.makeText(this, "Ошибка чтения файла: ${e.message}", Toast.LENGTH_LONG).show()
            appendLog("Ошибка импорта: ${e.message}")
        }
    }

    private fun parseAndShowConfig(raw: String): AwgConfig? {
        if (raw.isBlank()) {
            binding.tvSummary.text = "Вставьте содержимое .conf или импортируйте файл."
            return null
        }
        val config = AwgConfig.parse(raw)
        val errors = config.validate()
        currentConfig = config
        if (errors.isEmpty()) {
            binding.tvSummary.text = config.toSummary()
            appendLog("Конфигурация ${config.detectProtocolVersion()} успешно распознана.")
        } else {
            binding.tvSummary.text = "Ошибки в .conf:\n- " + errors.joinToString("\n- ") + "\n\n" + config.toSummary()
            appendLog("Найдены ошибки в конфигурации: ${errors.size}")
        }
        return config
    }

    private fun startProxy() {
        val raw = binding.etConfig.text?.toString().orEmpty()
        val config = parseAndShowConfig(raw) ?: return
        val errors = config.validate()
        if (errors.isNotEmpty()) {
            Toast.makeText(this, "Исправьте ошибки в .conf перед запуском", Toast.LENGTH_SHORT).show()
            return
        }
        val port = binding.etPort.text?.toString()?.toIntOrNull() ?: LocalProxyService.DEFAULT_PORT
        val proxyType = if (binding.rbSocks5Proxy.isChecked) {
            LocalProxyService.PROXY_TYPE_SOCKS5
        } else {
            LocalProxyService.PROXY_TYPE_HTTP
        }
        val intent = Intent(this, LocalProxyService::class.java).apply {
            action = LocalProxyService.ACTION_START
            putExtra(LocalProxyService.EXTRA_CONFIG, raw)
            putExtra(LocalProxyService.EXTRA_PORT, port)
            putExtra(LocalProxyService.EXTRA_PROXY_TYPE, proxyType)
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun stopProxy() {
        val intent = Intent(this, LocalProxyService::class.java).apply {
            action = LocalProxyService.ACTION_STOP
        }
        startService(intent)
    }

    private fun checkYoutube() {
        val port = binding.etPort.text?.toString()?.toIntOrNull() ?: LocalProxyService.DEFAULT_PORT
        if (!LocalProxyService.isServiceRunning) {
            appendLog("Прокси не запущен — сначала нажмите «Запустить прокси».")
            Toast.makeText(this, "Сначала запустите локальный прокси", Toast.LENGTH_SHORT).show()
            return
        }
        binding.btnCheckYoutube.isEnabled = false
        binding.tvYoutubeStatus.text = "Проверка YouTube через 127.0.0.1:$port..."
        lifecycleScope.launch {
            val proxyType = if (binding.rbSocks5Proxy.isChecked) {
                YouTubeChecker.ProxyType.SOCKS5
            } else {
                YouTubeChecker.ProxyType.HTTP
            }
            val result = YouTubeChecker.checkThroughProxy(port, proxyType)
            val report = result.toReport()
            binding.tvYoutubeStatus.text = report
            appendLog(report.replace("\n", " | "))
            binding.btnCheckYoutube.isEnabled = true
        }
    }

    private fun updateProxyUi(running: Boolean, port: Int) {
        if (running) {
            binding.tvProxyStatus.text = "Статус: работает (http://127.0.0.1:$port)"
            binding.btnToggleProxy.text = "Остановить прокси"
        } else {
            binding.tvProxyStatus.text = "Статус: остановлен"
            binding.btnToggleProxy.text = "Запустить прокси"
        }
    }

    private fun appendLog(message: String) {
        val line = "[${timeFmt.format(Date())}] $message\n"
        binding.tvLogs.append(line)
    }
}
