package com.example.idatawebview

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.view.KeyEvent
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

class MainActivity : Activity() {
    private val app get() = application as ScannerApplication
    private lateinit var status: TextView
    private lateinit var endpoints: TextView
    private lateinit var actionField: EditText
    private lateinit var extraField: EditText
    private lateinit var portField: EditText
    private lateinit var start: Button
    private lateinit var stop: Button
    private lateinit var hardwareSave: Button
    private val diagnosticButtons = mutableListOf<Button>()
    private var selectedSection = 0
    private lateinit var keyDiagnosticLog: TextView
    private lateinit var keyDiagnosticStatus: TextView
    private val keyDiagnosticRows = ArrayDeque<String>()

    private fun stopKeyDiagnostic() {
        KeyDiagnostic.active = false
        if (::keyDiagnosticStatus.isInitialized) keyDiagnosticStatus.text = "Диагностика остановлена"
    }

    private fun renderKeyDiagnostic() {
        keyDiagnosticLog.text = keyDiagnosticRows.joinToString("\n\n").ifEmpty { "Ожидание нажатия кнопки…" }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (KeyDiagnostic.active && resumed && selectedSection == 4 && hasWindowFocus()) {
            val action = when (event.action) {
                KeyEvent.ACTION_DOWN -> "down"
                KeyEvent.ACTION_UP -> "up"
                KeyEvent.ACTION_MULTIPLE -> "multiple"
                else -> event.action.toString()
            }
            val unicode = event.unicodeChar
            val symbol = if (unicode in 32..0x10FFFF && Character.isValidCodePoint(unicode) &&
                !Character.isISOControl(unicode)) String(Character.toChars(unicode)) else "—"
            val group = ButtonGroups.group(event.keyCode) ?: "unknown"
            val device = event.device
            keyDiagnosticRows.addFirst(
                "${KeyEvent.keyCodeToString(event.keyCode)} · $action · $group\n" +
                "KeyCode=${event.keyCode} ScanCode=${event.scanCode} Repeat=${event.repeatCount}\n" +
                "MetaState=0x${event.metaState.toString(16)} UnicodeChar=0x${unicode.toUInt().toString(16)} ($symbol)\n" +
                "DeviceId=${event.deviceId} Virtual=${device?.isVirtual} Source=0x${event.source.toString(16)}"
            )
            while (keyDiagnosticRows.size > 40) keyDiagnosticRows.removeLast()
            renderKeyDiagnostic()
        }
        return super.dispatchKeyEvent(event)
    }
    private lateinit var cameraPermissionStatus: TextView
    private lateinit var cameraGrant: Button
    private lateinit var overlayGrant: Button
    private lateinit var cameraAuto: CheckBox
    private lateinit var cameraBeep: CheckBox
    private lateinit var cameraTimeout: EditText
    private lateinit var cameraSave: Button
    private lateinit var buttonPermissionStatus: TextView
    private var cameraLoaded = false
    private var cameraSaving = false
    private var config: ScannerConfig? = null
    private var saving = false
    private var resumed = false
    private var destroyed = false
    private var autoStartPending = false
    private var notificationPermissionPending = false
    private val observer: () -> Unit = { render(); launchPending(); maybeMinimize() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A new app launch (including process recreation) gets one auto-start attempt.
        // A configuration change must not undo an explicit Stop.
        autoStartPending = !app.activityCreated || savedInstanceState == null ||
            savedInstanceState.getBoolean(STATE_AUTO_START_PENDING, false)
        app.activityCreated = true
        notificationPermissionPending = savedInstanceState?.getBoolean(STATE_NOTIFICATION_PERMISSION, false) ?: false
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val screen = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val heading = TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 24f
            setPadding(0, dp(6), 0, dp(8))
        }
        screen.addView(heading)
        val navigation = HorizontalScrollView(this).apply { isFillViewport = true; isHorizontalScrollBarEnabled = false }
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        navigation.addView(tabs)
        screen.addView(navigation)
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(content)
        screen.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        val sectionNames = listOf("Общий", "Аппаратный сканер", "Камера", "Bluetooth", "Кнопки")
        val panels = sectionNames.map {
            LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; content.addView(this) }
        }
        val tabButtons = mutableListOf<Button>()
        fun showSection(index: Int) {
            if (index != 4) stopKeyDiagnostic()
            selectedSection = index.coerceIn(panels.indices)
            panels.forEachIndexed { i, panel -> panel.visibility = if (i == selectedSection) View.VISIBLE else View.GONE }
            tabButtons.forEachIndexed { i, tab ->
                tab.isSelected = i == selectedSection
                tab.isEnabled = i != selectedSection
            }
            scroll.scrollTo(0, 0)
            navigation.post { navigation.smoothScrollTo(tabButtons[selectedSection].left, 0) }
        }
        sectionNames.forEachIndexed { i, name ->
            tabButtons.add(Button(this).apply {
                text = name; isAllCaps = false
                setOnClickListener { showSection(i) }
                tabs.addView(this)
            })
        }
        var root = panels[0]
        ViewCompat.setOnApplyWindowInsetsListener(screen) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left + dp(16), bars.top + dp(12), bars.right + dp(16), maxOf(bars.bottom, ime.bottom) + dp(12))
            insets
        }
        fun label(value: String, size: Float = 14f): TextView = TextView(this).apply {
            text = value; textSize = size; setPadding(0, dp(6), 0, dp(4)); root.addView(this)
        }
        fun field(caption: String, hintText: String, numeric: Boolean = false): EditText {
            label(caption)
            return EditText(this).apply {
                hint = hintText; setSingleLine(true)
                inputType = if (numeric) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                root.addView(this)
            }
        }
        fun button(caption: String, click: () -> Unit): Button = Button(this).apply {
            text = caption; isAllCaps = false; setOnClickListener { click() }; root.addView(this)
        }
        fun testButton(caption: String, path: String): Button =
            button(caption) { openChrome(path) }.also { diagnosticButtons.add(it) }
        label("Общие настройки", 20f)
        label("Локальный драйвер сканера. WebView не используется.")
        status = label("Загрузка настроек…", 16f)
        portField = field("Порт WebSocket (HTTP = порт + 1)", "8765", true)
        label("Сервер доступен только на этом устройстве (127.0.0.1). Подключение без авторизации.")
        start = button("Сохранить и запустить") { saveAndStart() }
        stop = button("Остановить сервис") { requestStop() }
        endpoints = label("", 15f)
        label("Сканы принимаются только при активной подписке WebSocket. Временная очередь RAM очищается при смене получателя.")
        label("Перед запуском заполните Action и Extra в разделе «Аппаратный сканер». Сохранение и запуск применяют порт и параметры Broadcast вместе.")
        root = panels[1]
        label("Аппаратный сканер", 20f)
        actionField = field("Broadcast Action", "com.example.idatawebview.SCAN")
        extraField = field("Extra — имя ключа", "data")
        hardwareSave = button("Сохранить и запустить") { saveAndStart() }
        testButton("Тест аппаратного сканера в Chrome", "/hardware-test.html")
        label("Откройте тестовую страницу и считайте штрихкод встроенным сканером. Приём зависит от настройки Broadcast производителя.")
        root = panels[2]
        label("Обычная камера", 20f)
        cameraPermissionStatus = label("")
        cameraGrant = button("Разрешить использование камеры") {
            app.startMinimize.cancel()
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQUEST_CAMERA)
        }
        overlayGrant = button("Разрешить отображение поверх приложений") {
            app.startMinimize.cancel()
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } catch (_: RuntimeException) {
                Toast.makeText(this, "Откройте специальные разрешения Android вручную.", Toast.LENGTH_LONG).show()
            }
        }
        cameraAuto = CheckBox(this).apply {
            text = "Автоматически открывать камеру по запросу WebSocket"
            root.addView(this)
        }
        cameraBeep = CheckBox(this).apply {
            text = "Звук после считывания"
            root.addView(this)
        }
        cameraTimeout = field("Тайм-аут камеры (5–120 секунд)", "60", true)
        cameraSave = button("Сохранить настройки камеры") { saveCameraSettings() }
        label("Камера автоматически закрывается после результата. Для автоматического открытия разрешите камеру и отображение поверх других приложений. Включайте автоматический режим только на доверенном ТСД: локальный WebSocket без авторизации.")
        testButton("Тест камеры в Chrome", "/camera-test.html")
        root = panels[3]
        label("Bluetooth", 20f)
        label("Bluetooth Classic SPP/RFCOMM пока не реализован. Раздел подготовлен для выбора сопряжённого сканера, разрешений и диагностики.")
        testButton("Тест Bluetooth в Chrome", "/bluetooth-test.html")
        root = panels[4]
        label("Передаваемые кнопки", 20f)
        buttonPermissionStatus = label("")
        label("Разрешайте только на доверенном устройстве. Локальный WebSocket без авторизации. Цифры и буквы могут передаваться, включая ввод паролей. Внешнее приложение отвечает за профиль. Защищённые системные клавиши не передаются.")
        label("Диагностика физических клавиш", 18f)
        label("Только на этом экране. Нажимайте тестовые клавиши, не вводите пароли. События не передаются в WebSocket и не блокируются диагностикой.")
        keyDiagnosticStatus = label("Диагностика остановлена")
        button("Начать диагностику") {
            if (resumed && selectedSection == 4 && hasWindowFocus()) {
                app.startMinimize.cancel()
                keyDiagnosticRows.clear()
                renderKeyDiagnostic()
                KeyDiagnostic.active = true
                keyDiagnosticStatus.text = "Диагностика активна"
            }
        }
        button("Остановить диагностику") { stopKeyDiagnostic() }
        button("Очистить журнал") { keyDiagnosticRows.clear(); renderKeyDiagnostic() }
        keyDiagnosticLog = label("Ожидание нажатия кнопки…")
        val buttons = app.buttonOptions()
        val buttonEnabled = CheckBox(this).apply { text = "Разрешить передачу кнопок"; isChecked = buttons.enabled; root.addView(this) }
        val profilePanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; root.addView(this) }
        val buttonNames = listOf("F1–F12", "Программируемые", "Навигация", "Подтверждение", "Триггеры сканирования (адаптер не настроен)", "Громкость", "Цифры 0–9", "Редактирование", "Буквы A–Z", "Модификаторы", "Символы")
        val modes = listOf("off", "pass", "block")
        val buttonRoot = root
        root = profilePanel
        label("Локальный профиль по умолчанию", 18f)
        val selectors = ButtonPolicy.groups.zip(buttonNames).associate { (group, name) ->
            label(name)
            val spinner = Spinner(this).apply {
                adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                    listOf("Выкл. (off)", "Передача (pass)", "Блокировка (block)"))
                setSelection(modes.indexOf(buttons.profile[group]).coerceAtLeast(0))
                isEnabled = group in ButtonPolicy.supported
                root.addView(this)
            }
            group to spinner
        }
        profilePanel.visibility = if (buttons.enabled) View.VISIBLE else View.GONE
        buttonEnabled.setOnCheckedChangeListener { _, checked ->
            try {
                app.prefs.setButtonsEnabled(checked)
                profilePanel.visibility = if (checked) View.VISIBLE else View.GONE
                renderButtonPermission()
            } catch (e: Exception) {
                app.reportError("Не удалось сохранить состояние кнопок.", e)
                buttonEnabled.isChecked = app.buttonOptions().enabled
            }
        }
        button("Сохранить локальный профиль") {
            val next = ButtonOptions(buttonEnabled.isChecked, selectors.mapValues { (group, spinner) ->
                if (group in ButtonPolicy.supported) modes[spinner.selectedItemPosition.coerceIn(0, 2)] else "off"
            })
            try {
                app.prefs.saveButtonOptions(next)
                renderButtonPermission()
                Toast.makeText(this, "Локальный профиль сохранён.", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) { app.reportError("Не удалось сохранить настройки кнопок.", e) }
        }
        button("Открыть специальные возможности Android") {
            app.startMinimize.cancel()
            try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            catch (_: RuntimeException) { Toast.makeText(this, "Откройте специальные возможности Android вручную.", Toast.LENGTH_LONG).show() }
        }
        label("Внешний профиль переопределяет указанные группы до закрытия WebSocket. Неуказанные группы наследуются из локального профиля.")
        root = buttonRoot
        testButton("Тест аппаратных кнопок в Chrome", "/buttons-test.html")
        setContentView(screen)
        showSection(savedInstanceState?.getInt(STATE_SELECTED_SECTION, 0) ?: 0)
        ViewCompat.requestApplyInsets(screen)
        render()
        app.io.execute {
            try {
                val loaded = app.prefs.config()
                val camera = app.prefs.cameraOptions()
                app.main.post {
                    if (!destroyed) {
                        config = loaded
                        actionField.setText(loaded.action); extraField.setText(loaded.extra)
                        portField.setText(loaded.port.toString())
                        cameraAuto.isChecked = camera.autoLaunch
                        cameraBeep.isChecked = camera.beep
                        cameraTimeout.setText(camera.timeoutSeconds.toString())
                        cameraLoaded = true
                        render()
                        maybeAutoStart()
                    }
                }
            } catch (e: Exception) { app.reportError("Не удалось загрузить настройки.", e) }
            app.updateCount()
        }
    }

    private fun render() {
        status.text = "Сервис: " + when {
            app.serviceRunning -> "работает"
            app.startRequested -> "запускается"
            else -> "остановлен"
        } + "\nПодключений WebSocket: ${app.clientCount}\nАктивная страница: " + if (app.activeClient) "есть" else "нет"
        status.append("\nОжидают подтверждения: ${app.pendingCount}")
        app.lastError?.let { status.append("\nОшибка: $it") }
        val editable = config != null && !saving && !app.startRequested
        listOf(actionField, extraField, portField, start, hardwareSave).forEach { it.isEnabled = editable }
        stop.isEnabled = !saving && (app.serviceRunning || app.startRequested)
        diagnosticButtons.forEach { it.isEnabled = app.serviceRunning && !saving && !app.startRequested && config != null }
        endpoints.text = config?.let { "WebSocket: ws://127.0.0.1:${it.port}/scan\nHTTP: ${it.pageOrigin}" } ?: ""
        renderCamera()
        renderButtonPermission()
    }

    private val buttonStatusRefresh = object : Runnable {
        override fun run() {
            if (!resumed || destroyed) return
            renderButtonPermission()
            app.main.postDelayed(this, 1000)
        }
    }

    private fun renderButtonPermission() {
        val state = ButtonDispatcher.profileState()
        val source = if (!app.buttonOptions().enabled) "Передача выключена" else when (state.source) {
            "external" -> "Внешний профиль"
            "local" -> "Локальный профиль"
            "off" -> "Отключено подписчиком"
            else -> "Нет активной подписки"
        }
        val enabled = app.buttonsAccessibilityEnabled()
        val connected = app.buttonsPermissionGranted()
        buttonPermissionStatus.text = "Разрешение AccessibilityService: " + (if (enabled) "включено" else "выключено") +
            "\nСлужба Android: " + (if (connected) "подключена" else "не подключена") +
            (if (enabled && !connected) "\nРазрешение включено, но служба не подключена. Выключите и включите службу в специальных возможностях. Если не помогло, перезагрузите ТСД и запустите приложение вручную, без force-stop." else "") +
            "\nФизическая клавиатура: " + (if (app.hardwareKeyboard()) "обнаружена" else "не обнаружена") +
            "\nДействующий профиль: $source\n" + state.modes.entries.joinToString(" · ") { "${it.key}: ${it.value}" }
    }

    private fun renderCamera() {
        val available = app.cameraAvailable()
        val camera = app.cameraPermissionGranted()
        val overlay = app.overlayPermissionGranted()
        cameraPermissionStatus.text = if (!available) "Камера устройства недоступна" else
            "Камера: ${if (camera) "разрешено" else "не разрешено"}\n" +
            "Поверх приложений: ${if (overlay) "разрешено" else "не разрешено"}\n" +
            "Автооткрытие: ${if (app.cameraAutoLaunchReady()) "готово" else "выключено или нет разрешений"}"
        cameraGrant.isEnabled = available && !camera
        overlayGrant.isEnabled = available && !overlay
        listOf(cameraAuto, cameraBeep, cameraTimeout, cameraSave).forEach {
            it.isEnabled = available && cameraLoaded && !cameraSaving
        }
    }

    private fun saveCameraSettings() {
        if (!cameraLoaded || cameraSaving) return
        val next = CameraOptions(cameraAuto.isChecked, cameraBeep.isChecked,
            cameraTimeout.text.toString().toIntOrNull() ?: -1)
        if (!next.isValid) {
            Toast.makeText(this, "Укажите тайм-аут от 5 до 120 секунд.", Toast.LENGTH_LONG).show()
            return
        }
        cameraSaving = true
        renderCamera()
        app.io.execute {
            try {
                app.prefs.saveCameraOptions(next)
                app.main.post {
                    if (!destroyed) {
                        cameraSaving = false; renderCamera()
                        Toast.makeText(this, "Настройки камеры сохранены.", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                app.reportError("Не удалось сохранить настройки камеры.", e)
                app.main.post { if (!destroyed) { cameraSaving = false; renderCamera() } }
            }
        }
    }

    private fun saveAndStart() {
        val next = ScannerConfig(actionField.text.toString().trim(), extraField.text.toString().trim(),
            portField.text.toString().toIntOrNull() ?: -1)
        if (!next.isValid) {
            Toast.makeText(this, "Проверьте Action/Extra в разделе «Аппаратный сканер» и порт 1024–65534 в разделе «Общий».", Toast.LENGTH_LONG).show()
            return
        }
        autoStartPending = false
        persistAndStart(next)
    }

    private fun maybeAutoStart() {
        if (!autoStartPending || !resumed || destroyed) return
        val next = config ?: return // Wait until persisted settings are loaded.
        autoStartPending = false // One attempt per launch, including on failure.
        if (!next.isValid || saving || app.serviceRunning || app.startRequested || app.pendingLaunch) return
        // Stop persisted enabled=false. A deliberate new app launch re-enables valid settings.
        persistAndStart(next)
    }

    private fun persistAndStart(next: ScannerConfig) {
        saving = true; render()
        app.clearError()
        app.io.execute {
            try {
                app.prefs.saveConfig(next, true)
                app.main.post {
                    app.startMinimize.request()
                    app.startRequested = true
                    app.pendingLaunch = true
                    if (!destroyed) {
                        config = next; saving = false; render(); launchPending()
                    }
                    app.notifyUi()
                }
            } catch (e: Exception) {
                app.reportError("Не удалось сохранить настройки.", e)
                app.main.post { if (!destroyed) { saving = false; render() } }
            }
        }
    }
    private fun launchPending() {
        if (!resumed || destroyed || !app.pendingLaunch) return
        app.pendingLaunch = false
        try {
            ContextCompat.startForegroundService(this, Intent(this, ScannerService::class.java).setAction(ScannerService.ACTION_START))
        } catch (e: Exception) {
            app.startMinimize.cancel()
            app.startRequested = false
            app.reportError("Не удалось запустить сервис.", e)
            render()
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && !notificationPermissionPending) {
            notificationPermissionPending = true
            try {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
            } catch (e: Exception) {
                // Notification permission is not a prerequisite for starting the FGS.
                notificationPermissionPending = false
                app.reportError("Не удалось запросить разрешение уведомлений.", e)
            }
        }
    }

    private fun maybeMinimize() {
        if (destroyed || isFinishing || !app.serviceRunning || app.startRequested) return
        val canMove = resumed && hasWindowFocus() && !notificationPermissionPending
        if (app.startMinimize.takeIfReady(canMove)) {
            // Move the UI task to the background; keep the foreground service alive.
            // Consume the request first so reopening Settings does not hide it again.
            if (!moveTaskToBack(true)) {
                Toast.makeText(this, "Сервис запущен. Android не разрешил свернуть окно.", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) stopKeyDiagnostic()
        if (hasFocus) maybeMinimize()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_NOTIFICATIONS) {
            notificationPermissionPending = false
            maybeMinimize()
        } else if (requestCode == REQUEST_CAMERA) {
            renderCamera()
        }
    }

    private fun requestStop() {
        autoStartPending = false
        app.startMinimize.cancel()
        app.pendingLaunch = false
        try { startService(Intent(this, ScannerService::class.java).setAction(ScannerService.ACTION_STOP)) }
        catch (e: Exception) { app.reportError("Не удалось остановить сервис.", e) }
    }
    private fun openChrome(path: String) {
        val uri = Uri.parse("${config?.pageOrigin ?: return}$path")
        try { startActivity(Intent(Intent.ACTION_VIEW, uri).setPackage("com.android.chrome")) }
        catch (_: Exception) {
            try { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
            catch (_: Exception) { Toast.makeText(this, "Браузер не найден.", Toast.LENGTH_LONG).show() }
        }
    }
    override fun onStart() { super.onStart(); app.observe(observer); render(); app.refreshQueue() }
    override fun onResume() {
        super.onResume()
        resumed = true
        app.main.removeCallbacks(buttonStatusRefresh)
        app.main.post(buttonStatusRefresh)
        renderCamera() // Refresh after returning from the overlay settings screen.
        renderButtonPermission()
        launchPending()
        maybeAutoStart()
        maybeMinimize()
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Explicitly reopening the running service is for settings/status.
        if (app.serviceRunning && !app.startRequested) app.startMinimize.cancel()
        // singleTask may reuse the existing Activity when the launcher icon is tapped.
        // Returning from Chrome or tapping the service notification is not a new launch.
        if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)) {
            autoStartPending = true
            maybeAutoStart()
        }
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_SELECTED_SECTION, selectedSection)
        outState.putBoolean(STATE_AUTO_START_PENDING, autoStartPending)
        outState.putBoolean(STATE_NOTIFICATION_PERMISSION, notificationPermissionPending)
        super.onSaveInstanceState(outState)
    }
    override fun onPause() { stopKeyDiagnostic(); resumed = false; app.main.removeCallbacks(buttonStatusRefresh); super.onPause() }
    override fun onStop() {
        app.unobserve(observer)
        // Home/another app already hid the UI; don't hide on a later return.
        // Preserve a pending request across rotation or the system permission prompt.
        if (!isChangingConfigurations && !notificationPermissionPending) app.startMinimize.cancel()
        super.onStop()
    }
    override fun onDestroy() { stopKeyDiagnostic(); keyDiagnosticRows.clear(); destroyed = true; super.onDestroy() }
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val STATE_SELECTED_SECTION = "selected_section"
        private const val STATE_AUTO_START_PENDING = "auto_start_pending"
        private const val STATE_NOTIFICATION_PERMISSION = "notification_permission_pending"
        private const val REQUEST_NOTIFICATIONS = 1
        private const val REQUEST_CAMERA = 2
    }
}
