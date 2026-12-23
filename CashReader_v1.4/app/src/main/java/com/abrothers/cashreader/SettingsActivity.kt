package com.abrothers.cashreader

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Spinner
import android.widget.Toast
import androidx.activity.ComponentActivity

class SettingsActivity : ComponentActivity() {
    private lateinit var settings: AppSettings
    private lateinit var speaker: Speaker
    private lateinit var selectTtsButton: Button
    private lateinit var languageButton: Button
    private lateinit var ttsOptions: View
    private lateinit var builtinOptions: View
    private var voices: List<String> = emptyList()

    private val voiceLangs = listOf("en" to "English", "ur" to "Urdu", "pa" to "Punjabi")
    private val languages = listOf("ur" to "Urdu (اردو)", "pa" to "Punjabi (پنجابی)", "en" to "English")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        settings = AppSettings(this)
        speaker = Speaker(this)
        selectTtsButton = findViewById(R.id.selectTtsButton)
        languageButton = findViewById(R.id.languageButton)
        ttsOptions = findViewById(R.id.ttsOptions)
        builtinOptions = findViewById(R.id.builtinOptions)

        val langSpinner = findViewById<Spinner>(R.id.voiceLangSpinner)
        val voiceSpinner = findViewById<Spinner>(R.id.voiceSpinner)
        langSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, voiceLangs.map { it.second })
        langSpinner.setSelection(voiceLangs.indexOfFirst { it.first == settings.voiceLang }.let { if (it >= 0) it else 0 })

        fun loadVoices() {
            voices = try {
                assets.list("voices/${settings.voiceLang}")?.sorted() ?: emptyList()
            } catch (e: Throwable) {
                ErrorLog.error(this, "List voices", e); emptyList()
            }
            voiceSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, voices)
            val idx = voices.indexOf(settings.voice).let { if (it >= 0) it else 0 }
            if (voices.isNotEmpty()) {
                voiceSpinner.setSelection(idx)
                settings.voice = voices[idx]
            }
            voiceSpinner.contentDescription = "Voice: ${voiceSpinner.selectedItem ?: ""}"
        }
        loadVoices()

        langSpinner.onPick("Voice language") { position ->
            val code = voiceLangs[position].first
            if (code != settings.voiceLang) {
                settings.voiceLang = code
                loadVoices()
            }
        }
        voiceSpinner.onPick("Voice") { position ->
            if (position < voices.size) settings.voice = voices[position]
        }

        val voiceSpeedSpinner = findViewById<Spinner>(R.id.voiceSpeedSpinner)
        voiceSpeedSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, AppSettings.SPEEDS.map { speedLabel(it) })
        voiceSpeedSpinner.setSelection(AppSettings.SPEEDS.indexOfFirst { it == settings.voiceSpeed }.let { if (it >= 0) it else 0 })
        voiceSpeedSpinner.onPick("Voice speed") { position -> settings.voiceSpeed = AppSettings.SPEEDS[position] }

        val speedSpinner = findViewById<Spinner>(R.id.speedSpinner)
        speedSpinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item,
            AppSettings.SPEEDS.map { speedLabel(it) }
        )
        val speedIndex = AppSettings.SPEEDS.indexOfFirst { it == settings.ttsSpeed }.let { if (it >= 0) it else 0 }
        speedSpinner.setSelection(speedIndex)
        speedSpinner.onPick("TTS speed") { position -> settings.ttsSpeed = AppSettings.SPEEDS[position] }

        val channelSpinner = findViewById<Spinner>(R.id.channelSpinner)
        channelSpinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item, AppSettings.CHANNELS.map { it.first }
        )
        channelSpinner.setSelection(settings.ttsChannel)
        channelSpinner.onPick("TTS channel") { position -> settings.ttsChannel = position }

        val flashSpinner = findViewById<Spinner>(R.id.flashModeSpinner)
        val flashModes = listOf("Off (use the Flashlight button)", "Automatic (on when light is low)", "Always on while scanning")
        flashSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, flashModes)
        flashSpinner.setSelection(settings.flashMode)
        flashSpinner.onPick("Flashlight mode") { position -> settings.flashMode = position }

        val autoUpdate = findViewById<CheckBox>(R.id.autoUpdateCheck)
        val updatePrefs = PlayerPrefs(this)
        autoUpdate.isChecked = updatePrefs.bool("autoUpdate")
        autoUpdate.setOnCheckedChangeListener { _, checked -> updatePrefs.put("autoUpdate", checked) }

        val calc = findViewById<CheckBox>(R.id.calculateCheck)
        calc.isChecked = settings.calculate
        calc.setOnCheckedChangeListener { _, checked -> settings.calculate = checked }

        val tts = findViewById<CheckBox>(R.id.ttsDefaultCheck)
        tts.isChecked = settings.ttsDefault
        applyMode(settings.ttsDefault)
        tts.setOnCheckedChangeListener { _, checked ->
            settings.ttsDefault = checked
            applyMode(checked)
        }

        selectTtsButton.setOnClickListener { pickEngine() }
        languageButton.setOnClickListener { pickLanguage() }
        refreshTtsButtons()

        findViewById<Button>(R.id.testTtsButton).setOnClickListener {
            speaker.stop(); speaker.say(Phrases.amountEn(100), Phrases.amountUr(100), null, null, Phrases.amountPa(100))
        }
        findViewById<Button>(R.id.testCustomButton).setOnClickListener {
            speaker.speakAmount(100, false, settings.voice)
        }
        findViewById<Button>(R.id.aboutButton).setOnClickListener {
            startActivity(Intent(this, AboutActivity::class.java))
        }
    }

    private fun Spinner.onPick(label: String, action: (Int) -> Unit) {
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                action(position)
                contentDescription = "$label: ${selectedItem ?: ""}"
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        contentDescription = "$label: ${selectedItem ?: ""}"
    }

    private fun speedLabel(v: Float): String =
        "%.2f".format(v).trimEnd('0').trimEnd('.').let { t -> if (t.contains('.')) t else "$t.0" }

    private fun applyMode(tts: Boolean) {
        ttsOptions.visibility = if (tts) View.VISIBLE else View.GONE
        builtinOptions.visibility = if (tts) View.GONE else View.VISIBLE
    }

    private fun engineLabel(): String {
        val pkg = settings.ttsEngine
        if (pkg.isEmpty()) return "Default"
        val info = speaker.engines().firstOrNull { it.name == pkg }
        return info?.label?.toString() ?: pkg
    }

    private fun refreshTtsButtons() {
        selectTtsButton.text = "Select TTS: " + engineLabel()

        languageButton.visibility = if (settings.ttsEngine.isNotEmpty()) View.VISIBLE else View.GONE
        languageButton.text = "Language: " + Phrases.languageName(settings.ttsLang)
    }

    private fun pickEngine() {
        val engines = speaker.engines()
        if (engines.isEmpty()) {
            Toast.makeText(this, "TTS is still starting, try again in a moment", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = engines.map { it.label?.toString() ?: it.name }.toTypedArray()
        val selected = engines.indexOfFirst { it.name == settings.ttsEngine }
        AlertDialog.Builder(this)
            .setTitle("Select TTS")
            .setSingleChoiceItems(labels, selected) { dialog, which ->
                val pkg = engines[which].name
                settings.ttsEngine = pkg
                speaker.setEngine(pkg)
                refreshTtsButtons()
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun pickLanguage() {
        var shown = languages
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(32, 16, 32, 0)
        val search = EditText(this)
        search.hint = "Search"
        search.inputType = InputType.TYPE_CLASS_TEXT
        val list = ListView(this)
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, shown.map { it.second }.toMutableList())
        list.adapter = adapter
        box.addView(search)
        box.addView(list)
        val dialog = AlertDialog.Builder(this)
            .setTitle("Language")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .create()
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString()?.trim()?.lowercase() ?: ""
                shown = languages.filter { it.second.lowercase().contains(q) || it.first.contains(q) }
                adapter.clear()
                adapter.addAll(shown.map { it.second })
            }
        })
        list.setOnItemClickListener { _, _, position, _ ->
            if (position < shown.size) chooseLanguage(shown[position].first)
            dialog.dismiss()
        }
        dialog.show()
    }

    private fun chooseLanguage(code: String) {
        settings.ttsLang = code
        refreshTtsButtons()
        if ((code == "ur" || code == "pa") && !speaker.languageAvailable(code)) {
            Toast.makeText(
                this,
                "This TTS has no ${Phrases.languageName(code)} voice. Install it in phone Settings > Text-to-speech, or pick another TTS.",
                Toast.LENGTH_LONG
            ).show()
        }
        speaker.stop()
        speaker.say(Phrases.amountEn(100), Phrases.amountUr(100), null, null, Phrases.amountPa(100))
    }

    override fun onPause() {
        super.onPause()
        speaker.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        speaker.shutdown()
    }
}
