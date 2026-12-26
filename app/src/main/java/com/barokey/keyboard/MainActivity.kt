package com.barokey.keyboard

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import com.barokey.keyboard.ai.GeminiCorrector
import com.barokey.keyboard.data.CorrectionStyle
import com.barokey.keyboard.data.Prefs
import com.barokey.keyboard.data.TriggerMode
import com.barokey.keyboard.reply.ReplyStore
import com.barokey.keyboard.update.AppUpdateInfo
import com.barokey.keyboard.update.UpdateCheckResult
import com.barokey.keyboard.update.UpdateChecker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : AppCompatActivity() {

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val corrector = GeminiCorrector()

    private lateinit var mainScrollView: ScrollView
    private lateinit var tvAppVersion: TextView
    private lateinit var tvCheckUpdate: TextView
    private lateinit var cardUpdate: LinearLayout
    private lateinit var tvUpdateTitle: TextView
    private lateinit var tvUpdateNotes: TextView
    private lateinit var pbUpdateDownload: ProgressBar
    private lateinit var btnInstallUpdate: Button
    private lateinit var cardBookmarks: LinearLayout
    private lateinit var etNewBookmark: EditText
    private lateinit var btnAddBookmark: Button
    private lateinit var llBookmarkList: LinearLayout
    private lateinit var tvSetupStatus: TextView
    private lateinit var btnEnableIme: Button
    private lateinit var btnSelectIme: Button
    private lateinit var etApiKey: EditText
    private lateinit var tvApiTestResult: TextView
    private lateinit var btnTestApi: Button
    private lateinit var swAutoCorrect: SwitchCompat
    private lateinit var rgModel: RadioGroup
    private lateinit var rgTrigger: RadioGroup
    private lateinit var tvPauseLabel: TextView
    private lateinit var sbPauseDelay: SeekBar
    private lateinit var rgStyle: RadioGroup
    private lateinit var swHaptic: SwitchCompat
    private lateinit var swLargeHeight: SwitchCompat

    private var availableUpdate: AppUpdateInfo? = null
    private var downloadedApkFile: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        mainScrollView = findViewById(R.id.mainScrollView)
        tvAppVersion = findViewById(R.id.tvAppVersion)
        tvCheckUpdate = findViewById(R.id.tvCheckUpdate)
        cardUpdate = findViewById(R.id.cardUpdate)
        tvUpdateTitle = findViewById(R.id.tvUpdateTitle)
        tvUpdateNotes = findViewById(R.id.tvUpdateNotes)
        pbUpdateDownload = findViewById(R.id.pbUpdateDownload)
        btnInstallUpdate = findViewById(R.id.btnInstallUpdate)
        cardBookmarks = findViewById(R.id.cardBookmarks)
        etNewBookmark = findViewById(R.id.etNewBookmark)
        btnAddBookmark = findViewById(R.id.btnAddBookmark)
        llBookmarkList = findViewById(R.id.llBookmarkList)
        tvSetupStatus = findViewById(R.id.tvSetupStatus)
        btnEnableIme = findViewById(R.id.btnEnableIme)
        btnSelectIme = findViewById(R.id.btnSelectIme)
        etApiKey = findViewById(R.id.etApiKey)
        tvApiTestResult = findViewById(R.id.tvApiTestResult)
        btnTestApi = findViewById(R.id.btnTestApi)
        swAutoCorrect = findViewById(R.id.swAutoCorrect)
        rgModel = findViewById(R.id.rgModel)
        rgTrigger = findViewById(R.id.rgTrigger)
        tvPauseLabel = findViewById(R.id.tvPauseLabel)
        sbPauseDelay = findViewById(R.id.sbPauseDelay)
        rgStyle = findViewById(R.id.rgStyle)
        swHaptic = findViewById(R.id.swHaptic)
        swLargeHeight = findViewById(R.id.swLargeHeight)

        tvAppVersion.text = "v${BuildConfig.VERSION_NAME}"

        setupButtons()
        setupUpdater()
        setupBookmarkManager()
        setupPreferencesUi()
        handleIntentFocus(intent)
        checkForUpdates(userInitiated = false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntentFocus(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshImeStatus()
        renderBookmarkList()
    }

    private fun setupUpdater() {
        tvCheckUpdate.setOnClickListener {
            checkForUpdates(userInitiated = true)
        }

        btnInstallUpdate.setOnClickListener {
            val existingFile = downloadedApkFile
            if (existingFile != null && existingFile.exists()) {
                UpdateChecker.launchInstaller(this, existingFile)
                return@setOnClickListener
            }

            val info = availableUpdate ?: return@setOnClickListener
            btnInstallUpdate.isEnabled = false
            btnInstallUpdate.text = "다운로드 준비 중..."
            pbUpdateDownload.visibility = View.VISIBLE
            pbUpdateDownload.progress = 0

            uiScope.launch {
                val res = UpdateChecker.downloadApk(this@MainActivity, info.apkUrl) { pct ->
                    pbUpdateDownload.progress = pct
                    btnInstallUpdate.text = "다운로드 중... ${pct}%"
                }
                btnInstallUpdate.isEnabled = true
                res.onSuccess { apkFile ->
                    downloadedApkFile = apkFile
                    btnInstallUpdate.text = "지금 업데이트 설치"
                    UpdateChecker.launchInstaller(this@MainActivity, apkFile)
                }.onFailure { err ->
                    pbUpdateDownload.visibility = View.GONE
                    btnInstallUpdate.text = "다시 시도"
                    Toast.makeText(
                        this@MainActivity,
                        "업데이트 다운로드 실패: ${err.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun checkForUpdates(userInitiated: Boolean) {
        if (userInitiated) {
            tvCheckUpdate.text = "확인 중..."
            tvCheckUpdate.isEnabled = false
        }

        uiScope.launch {
            Prefs.setLastUpdateCheckMs(this@MainActivity, System.currentTimeMillis())
            val result = UpdateChecker.checkForUpdate(BuildConfig.VERSION_CODE)
            if (userInitiated) {
                tvCheckUpdate.text = "업데이트 확인"
                tvCheckUpdate.isEnabled = true
            }

            when (result) {
                is UpdateCheckResult.Available -> {
                    availableUpdate = result.info
                    downloadedApkFile = null
                    Prefs.setCachedLatestVersion(
                        this@MainActivity,
                        result.info.versionCode,
                        result.info.versionName
                    )
                    cardUpdate.visibility = View.VISIBLE
                    tvUpdateTitle.text = "새 버전 v${result.info.versionName} 업데이트 가능"
                    tvUpdateNotes.text = result.info.notes.ifBlank {
                        "GitHub에 새 버전이 자동 배포되었습니다. 기존 설정과 API 키는 그대로 유지됩니다."
                    }
                    pbUpdateDownload.visibility = View.GONE
                    btnInstallUpdate.text = "지금 업데이트 설치"
                }
                is UpdateCheckResult.UpToDate -> {
                    Prefs.setCachedLatestVersion(
                        this@MainActivity,
                        BuildConfig.VERSION_CODE,
                        BuildConfig.VERSION_NAME
                    )
                    cardUpdate.visibility = View.GONE
                    if (userInitiated) {
                        Toast.makeText(
                            this@MainActivity,
                            "현재 최신 버전(v${BuildConfig.VERSION_NAME})을 사용 중입니다 ✓",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                is UpdateCheckResult.Error -> {
                    if (userInitiated) {
                        Toast.makeText(
                            this@MainActivity,
                            result.message,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }
    }

    private fun handleIntentFocus(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_FOCUS_BOOKMARKS, false) == true) {
            mainScrollView.post {
                mainScrollView.smoothScrollTo(0, cardBookmarks.top)
                etNewBookmark.requestFocus()
            }
        }
    }

    private fun setupBookmarkManager() {
        btnAddBookmark.setOnClickListener {
            val text = etNewBookmark.text.toString().trim()
            if (text.isEmpty()) {
                Toast.makeText(this, "추가할 북마크 문구를 입력해주세요", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (Prefs.addBookmark(this, text)) {
                etNewBookmark.setText("")
                renderBookmarkList()
                Toast.makeText(this, "북마크 문구가 저장되었습니다 ✓", Toast.LENGTH_SHORT).show()
            }
        }
        renderBookmarkList()
    }

    private fun renderBookmarkList() {
        llBookmarkList.removeAllViews()
        val items = Prefs.getBookmarks(this)
        if (items.isEmpty()) {
            val empty = TextView(this).apply {
                text = "아직 등록된 북마크 문구가 없습니다."
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.kb_key_hint))
                textSize = 13f
                setPadding(dp(4), dp(4), dp(4), dp(4))
            }
            llBookmarkList.addView(empty)
            return
        }

        items.forEachIndexed { idx, phrase ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_input)
                setPadding(dp(12), dp(9), dp(8), dp(9))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(8)
                }
            }

            val textTv = TextView(this).apply {
                text = phrase
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.app_text_primary))
                textSize = 13.5f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val delBtn = TextView(this).apply {
                text = "삭제"
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.kb_error))
                textSize = 12.5f
                setPadding(dp(10), dp(4), dp(6), dp(4))
                setOnClickListener {
                    Prefs.removeBookmark(this@MainActivity, idx)
                    renderBookmarkList()
                }
            }

            row.addView(textTv)
            row.addView(delBtn)
            llBookmarkList.addView(row)
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()

    companion object {
        const val EXTRA_FOCUS_BOOKMARKS = "focus_bookmarks"
    }

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }

    private fun setupButtons() {
        btnEnableIme.setOnClickListener {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }

        btnSelectIme.setOnClickListener {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showInputMethodPicker()
        }

        findViewById<TextView>(R.id.tvGetApiKey).setOnClickListener {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))
            startActivity(intent)
        }

        findViewById<Button>(R.id.btnSaveKey).setOnClickListener {
            val key = etApiKey.text.toString().trim()
            Prefs.setApiKey(this, key)
            val msg = if (key.isEmpty()) "API 키가 삭제되었습니다" else "API 키가 저장되었습니다 ✓"
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnBackToKeyboard).setOnClickListener {
            finish()
        }

        btnTestApi.setOnClickListener {
            val key = etApiKey.text.toString().trim()
            if (key.isEmpty()) {
                Toast.makeText(this, "먼저 Gemini API 키를 입력해주세요", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            Prefs.setApiKey(this, key)
            val model = Prefs.getModel(this)

            btnTestApi.isEnabled = false
            tvApiTestResult.visibility = View.VISIBLE
            tvApiTestResult.setTextColor(ContextCompat.getColor(this, R.color.kb_accent))
            tvApiTestResult.text = "✨ $model 모델로 교정 테스트 중..."

            uiScope.launch {
                val (ok, resultText) = corrector.testConnection(key, model)
                btnTestApi.isEnabled = true
                tvApiTestResult.setTextColor(
                    ContextCompat.getColor(
                        this@MainActivity,
                        if (ok) R.color.app_text_primary else R.color.kb_error
                    )
                )
                tvApiTestResult.text = resultText
            }
        }
    }

    private fun blueRadioTint(): ColorStateList {
        val blue = ContextCompat.getColor(this, R.color.kb_accent)
        val gray = ContextCompat.getColor(this, R.color.kb_key_hint)
        return ColorStateList(
            arrayOf(
                intArrayOf(android.R.attr.state_checked),
                intArrayOf(-android.R.attr.state_checked)
            ),
            intArrayOf(blue, gray)
        )
    }

    private fun applyBlueSwitchTint(sw: SwitchCompat) {
        val blue = ContextCompat.getColor(this, R.color.kb_accent)
        val blueTrack = Color.argb(120, Color.red(blue), Color.green(blue), Color.blue(blue))
        val offThumb = Color.parseColor("#CBD5E1")
        val offTrack = Color.parseColor("#334155")
        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf(-android.R.attr.state_checked)
        )
        sw.thumbTintList = ColorStateList(states, intArrayOf(blue, offThumb))
        sw.trackTintList = ColorStateList(states, intArrayOf(blueTrack, offTrack))
    }

    private fun setupPreferencesUi() {
        etApiKey.setText(Prefs.getApiKey(this))
        val radioTint = blueRadioTint()

        applyBlueSwitchTint(swAutoCorrect)
        swAutoCorrect.isChecked = Prefs.isAutoCorrectEnabled(this)
        swAutoCorrect.setOnCheckedChangeListener { _, isChecked ->
            Prefs.setAutoCorrectEnabled(this, isChecked)
        }

        // Model radio group
        val savedModel = Prefs.getModel(this)
        Prefs.MODEL_OPTIONS.forEachIndexed { idx, opt ->
            val rb = RadioButton(this).apply {
                id = View.generateViewId()
                text = opt.label
                tag = opt.id
                buttonTintList = radioTint
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.app_text_primary))
                textSize = 13.5f
                isChecked = (opt.id == savedModel) || (idx == 0 && Prefs.MODEL_OPTIONS.none { it.id == savedModel })
            }
            rgModel.addView(rb)
        }
        rgModel.setOnCheckedChangeListener { group, checkedId ->
            val rb = group.findViewById<RadioButton>(checkedId) ?: return@setOnCheckedChangeListener
            val modelId = rb.tag as? String ?: return@setOnCheckedChangeListener
            Prefs.setModel(this, modelId)
        }

        // Trigger mode radio group
        val savedTrigger = Prefs.getTriggerMode(this)
        TriggerMode.entries.forEach { mode ->
            val rb = RadioButton(this).apply {
                id = View.generateViewId()
                text = mode.label
                tag = mode
                buttonTintList = radioTint
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.app_text_primary))
                textSize = 13.5f
                isChecked = (mode == savedTrigger)
            }
            rgTrigger.addView(rb)
        }
        rgTrigger.setOnCheckedChangeListener { group, checkedId ->
            val rb = group.findViewById<RadioButton>(checkedId) ?: return@setOnCheckedChangeListener
            val mode = rb.tag as? TriggerMode ?: return@setOnCheckedChangeListener
            Prefs.setTriggerMode(this, mode)
        }

        // Pause delay seekbar: 400ms .. 1600ms (step 100ms, 13 steps 0..12)
        val savedPauseMs = Prefs.getPauseDelayMs(this)
        val initialStep = ((savedPauseMs - 400L) / 100L).toInt().coerceIn(0, 12)
        sbPauseDelay.progress = initialStep
        updatePauseLabel(400L + initialStep * 100L)
        sbPauseDelay.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val ms = 400L + progress * 100L
                updatePauseLabel(ms)
                if (fromUser) {
                    Prefs.setPauseDelayMs(this@MainActivity, ms)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        // Correction style radio group
        val savedStyle = Prefs.getCorrectionStyle(this)
        CorrectionStyle.entries.forEach { style ->
            val rb = RadioButton(this).apply {
                id = View.generateViewId()
                text = style.label
                tag = style
                buttonTintList = radioTint
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.app_text_primary))
                textSize = 13.5f
                isChecked = (style == savedStyle)
            }
            rgStyle.addView(rb)
        }
        rgStyle.setOnCheckedChangeListener { group, checkedId ->
            val rb = group.findViewById<RadioButton>(checkedId) ?: return@setOnCheckedChangeListener
            val style = rb.tag as? CorrectionStyle ?: return@setOnCheckedChangeListener
            Prefs.setCorrectionStyle(this, style)
        }

        applyBlueSwitchTint(swHaptic)
        swHaptic.isChecked = Prefs.isHapticEnabled(this)
        swHaptic.setOnCheckedChangeListener { _, isChecked ->
            Prefs.setHapticEnabled(this, isChecked)
        }

        applyBlueSwitchTint(swLargeHeight)
        swLargeHeight.isChecked = Prefs.isLargeHeight(this)
        swLargeHeight.setOnCheckedChangeListener { _, isChecked ->
            Prefs.setLargeHeight(this, isChecked)
        }

        val swReplies = findViewById<SwitchCompat>(R.id.swReplySuggestions)
        applyBlueSwitchTint(swReplies)
        swReplies.isChecked = Prefs.isReplySuggestionsEnabled(this)
        swReplies.setOnCheckedChangeListener { _, isChecked ->
            Prefs.setReplySuggestionsEnabled(this, isChecked)
        }
        findViewById<View>(R.id.btnClearReplies).setOnClickListener {
            ReplyStore.clear(this)
            Toast.makeText(this, "학습한 답변을 모두 지웠습니다", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updatePauseLabel(ms: Long) {
        val sec = ms / 1000.0
        tvPauseLabel.text = String.format("입력 멈춤 대기 시간: %.1f초", sec)
    }

    private fun refreshImeStatus() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        val isEnabled = imm.enabledInputMethodList.any { it.packageName == packageName }
        val defaultIme = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD).orEmpty()
        val isSelected = defaultIme.startsWith("$packageName/")

        when {
            isEnabled && isSelected -> {
                tvSetupStatus.text = "✓ 바로키 AI 키보드가 활성화되고 기본 키보드로 선택되었습니다!"
                tvSetupStatus.setTextColor(ContextCompat.getColor(this, R.color.app_text_primary))
                btnEnableIme.text = "① 활성화 완료 ✓"
                btnSelectIme.text = "② 선택 완료 ✓"
            }
            isEnabled -> {
                tvSetupStatus.text = "✓ 1단계 완료! 이제 ② 키보드 선택 버튼을 눌러 '바로키 AI 키보드'를 골라주세요."
                tvSetupStatus.setTextColor(ContextCompat.getColor(this, R.color.kb_warn))
                btnEnableIme.text = "① 활성화 완료 ✓"
                btnSelectIme.text = "② 키보드 선택"
            }
            else -> {
                tvSetupStatus.text = "① 키보드 활성화에서 '바로키 AI 키보드'를 켠 뒤, ② 키보드 선택에서 골라주세요."
                tvSetupStatus.setTextColor(ContextCompat.getColor(this, R.color.app_text_secondary))
                btnEnableIme.text = "① 키보드 활성화"
                btnSelectIme.text = "② 키보드 선택"
            }
        }
    }
}
