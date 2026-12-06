package com.example.squadratskaroo

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.widget.*
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var accountLabel: TextView
    private lateinit var modeSpinner: Spinner
    private lateinit var dwellSeek: SeekBar
    private lateinit var layerControls: Map<Layer, LayerControls>
    private lateinit var redrawDistanceInput: EditText
    private lateinit var downloadButton: Button
    private lateinit var status: TextView
    private lateinit var cacheLabel: TextView
    private var updateAfterLogin = false

    /** HEX input with presets, live preview and an opacity slider. */
    private inner class ColorPicker(val input: EditText, val opacitySeek: SeekBar, val minOpacity: Int) {
        var opacity: Int
            get() = opacitySeek.progress + minOpacity
            set(value) { opacitySeek.progress = value - minOpacity }
        val rgb: Int get() = parseRgb(input.text.toString())
        fun setRgb(rgb: Int) = input.setText(hex(rgb))
    }

    private class LayerControls(
        val line: ColorPicker,
        val widthSeek: SeekBar,
        val collected: ColorPicker,
        val radiusInput: EditText,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        loadSettings()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        val scroll = ScrollView(this)
        scroll.addView(root)

        root.addView(label("Kuadrats", 24f))

        accountLabel = label("", 14f)
        root.addView(accountLabel)
        root.addView(button("Log in to Squadrats") { openLogin(updateAfter = false) })

        root.addView(section("Collecting"))
        root.addView(label("Collect mode"))
        modeSpinner = Spinner(this)
        modeSpinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item,
            listOf("Dwell", "Immediate")
        )
        root.addView(modeSpinner)
        dwellSeek = addSlider(root, max = 59) { "Time inside: ${it + 1} sec." }

        layerControls = mapOf(
            Layer.SQUADRATS to addLayerBlock(root, "Squadrats (big, zoom 14)"),
            Layer.SQUADRATINHOS to addLayerBlock(root, "Squadratinhos (small, zoom 17)"),
        )

        root.addView(section("Map"))
        root.addView(label("Redraw the grid every N meters of travel"))
        redrawDistanceInput = numberInput(SettingsStore.DEFAULT_REDRAW_DISTANCE_M)
        root.addView(redrawDistanceInput, matchWrap())

        root.addView(button("Save") {
            runCatching { persistSettings() }
                .onSuccess { status.text = "Saved" }
                .onFailure { status.text = "Save error: ${it.message}" }
        })

        downloadButton = button("Update") {
            runCatching { persistSettings() }
                .onSuccess { startDownload() }
                .onFailure { status.text = "Settings error: ${it.message}" }
        }
        root.addView(downloadButton)

        root.addView(button("Reset cache") {
            SettingsStore.clearCache(this)
            updateCacheLabel()
            status.text = "Cache cleared"
        })

        status = label("", 14f)
        root.addView(status)
        cacheLabel = label("", 13f)
        root.addView(cacheLabel)
        root.addView(label("Changes apply to a running ride map immediately.", 12f))
        setContentView(scroll)
    }

    private fun addLayerBlock(root: LinearLayout, title: String): LayerControls {
        root.addView(section(title))
        val line = addColorPicker(root, "Line color (uncollected)", minOpacity = SettingsStore.MIN_LINE_OPACITY)
        val width = addSlider(root, max = SettingsStore.MAX_LINE_WIDTH - 1) { "Line width: ${it + 1}" }
        val collected = addColorPicker(root, "Line color (collected this ride), opacity 0% = hide", minOpacity = 0)
        root.addView(label("Visible radius, m"))
        val radius = numberInput(0)
        root.addView(radius, matchWrap())
        return LayerControls(line, width, collected, radius)
    }

    /** Title, row of preset swatches, HEX input with live preview, opacity slider. */
    private fun addColorPicker(root: LinearLayout, title: String, minOpacity: Int): ColorPicker {
        root.addView(label(title, 14f))

        val input = EditText(this).apply {
            isSingleLine = true
            hint = "#RRGGBB"
        }
        val preview = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 11f
        }

        val presets = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        SettingsStore.PRESET_COLORS.distinct().forEach { hex ->
            val swatch = TextView(this).apply {
                background = swatchDrawable(Color.parseColor(hex), 255)
                contentDescription = hex
                setOnClickListener { input.setText(hex.uppercase()) }
            }
            presets.addView(swatch, LinearLayout.LayoutParams(dp(32), dp(32)).apply {
                marginEnd = dp(6)
            })
        }
        root.addView(HorizontalScrollView(this).apply { addView(presets) }, matchWrap())

        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        inputRow.addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        inputRow.addView(preview, LinearLayout.LayoutParams(dp(48), dp(32)).apply { marginStart = dp(8) })
        root.addView(inputRow, matchWrap())

        var created: ColorPicker? = null
        val opacitySeek = addSlider(root, max = 100 - minOpacity) {
            created?.let { p -> updatePreview(preview, p) }
            "Opacity: ${it + minOpacity}%"
        }
        val picker = ColorPicker(input, opacitySeek, minOpacity)
        created = picker
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = updatePreview(preview, picker)
        })
        updatePreview(preview, picker)
        return picker
    }

    private fun updatePreview(preview: TextView, picker: ColorPicker) {
        val rgb = runCatching { picker.rgb }.getOrNull()
        if (rgb == null) {
            preview.background = swatchDrawable(Color.TRANSPARENT, 0)
            preview.text = "?"
        } else {
            preview.background = swatchDrawable(rgb, picker.opacity * 255 / 100)
            preview.text = if (picker.opacity == 0) "off" else ""
        }
    }

    /** Adds a label + SeekBar; [text] maps progress to the label text. */
    private fun addSlider(root: LinearLayout, max: Int, text: (Int) -> String): SeekBar {
        val caption = label(text(0))
        root.addView(caption)
        val seek = SeekBar(this).apply { this.max = max }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                caption.text = text(progress)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        root.addView(seek)
        return seek
    }

    private fun startDownload() {
        status.text = "Downloading…"
        downloadButton.isEnabled = false
        io.execute {
            try {
                val count = SquadratsDownloader.download(this)
                runOnUiThread {
                    status.text = "Squares loaded: $count"
                    downloadButton.isEnabled = true
                    updateCacheLabel()
                }
            } catch (e: AuthRequiredException) {
                runOnUiThread {
                    downloadButton.isEnabled = true
                    status.text = "${e.message}. Opening login…"
                    openLogin(updateAfter = true)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "Download error: $e"
                    downloadButton.isEnabled = true
                }
            }
        }
    }

    private fun openLogin(updateAfter: Boolean) {
        updateAfterLogin = updateAfter
        @Suppress("DEPRECATION")
        startActivityForResult(Intent(this, LoginActivity::class.java), REQUEST_LOGIN)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_LOGIN) return
        updateAccountLabel()
        if (resultCode == RESULT_OK) {
            status.text = "Logged in"
            if (updateAfterLogin) startDownload()
        } else {
            status.text = "Login cancelled"
        }
        updateAfterLogin = false
    }

    private fun updateCacheLabel() {
        val hasFile = getFileStreamPath(SettingsStore.CACHE_FILE).exists()
        cacheLabel.text =
            if (hasFile) "In cache: ${SettingsStore.cachedSquareCount(this)} squadrats"
            else "Cache is empty"
    }

    private fun updateAccountLabel() {
        val auth = SettingsStore.auth(this)
        accountLabel.text = when {
            auth == null -> "Not logged in"
            auth.expiresAtMs > 0 -> "Account: ${auth.userId}\nToken valid until " +
                DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                    .format(Date(auth.expiresAtMs))
            else -> "Account: ${auth.userId}"
        }
    }

    private fun loadSettings() {
        updateAccountLabel()
        modeSpinner.setSelection(if (SettingsStore.mode(this) == SettingsStore.MODE_IMMEDIATE) 1 else 0)
        dwellSeek.progress = SettingsStore.dwellSeconds(this) - 1
        layerControls.forEach { (layer, c) -> showStyle(c, SettingsStore.layerStyle(this, layer)) }
        redrawDistanceInput.setText(SettingsStore.redrawDistanceMeters(this).toString())
        updateCacheLabel()
    }

    private fun showStyle(c: LayerControls, style: LayerStyle) {
        c.line.opacity = style.lineOpacity
        c.line.setRgb(style.lineRgb)
        c.widthSeek.progress = style.lineWidth - 1
        c.collected.opacity = style.collectedOpacity
        c.collected.setRgb(style.collectedRgb)
        c.radiusInput.setText(style.radiusMeters.toString())
    }

    private fun persistSettings() {
        // Parse everything first so an invalid field saves nothing.
        val styles = layerControls.mapValues { (layer, c) ->
            LayerStyle(
                lineRgb = c.line.rgb,
                lineOpacity = c.line.opacity,
                lineWidth = c.widthSeek.progress + 1,
                collectedRgb = c.collected.rgb,
                collectedOpacity = c.collected.opacity,
                radiusMeters = parseMeters(c.radiusInput, layer.defaults.radiusMeters),
            )
        }

        SettingsStore.saveMode(
            this,
            if (modeSpinner.selectedItemPosition == 1)
                SettingsStore.MODE_IMMEDIATE else SettingsStore.MODE_DWELL
        )
        SettingsStore.saveDwellSeconds(this, dwellSeek.progress + 1)
        styles.forEach { (layer, style) ->
            // Show the clamped values actually stored.
            showStyle(layerControls.getValue(layer), SettingsStore.saveLayerStyle(this, layer, style))
        }
        val redraw = SettingsStore.saveRedrawDistance(
            this, parseMeters(redrawDistanceInput, SettingsStore.DEFAULT_REDRAW_DISTANCE_M)
        )
        redrawDistanceInput.setText(redraw.toString())
    }

    private fun parseMeters(input: EditText, default: Int): Int =
        input.text.toString().trim().toIntOrNull() ?: default

    private fun parseRgb(raw: String): Int {
        val value = raw.trim().removePrefix("#")
        require(value.matches(Regex("[0-9a-fA-F]{6}"))) { "Color must be in format #RRGGBB" }
        return Color.parseColor("#$value") and 0xFFFFFF
    }

    private fun hex(rgb: Int) = String.format("#%06X", 0xFFFFFF and rgb)

    private fun swatchDrawable(rgb: Int, alpha: Int) = GradientDrawable().apply {
        setColor(Color.argb(alpha, Color.red(rgb), Color.green(rgb), Color.blue(rgb)))
        cornerRadius = dp(4).toFloat()
        setStroke(dp(1), Color.GRAY)
    }

    private fun numberInput(default: Int) = EditText(this).apply {
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_NUMBER
        if (default > 0) hint = default.toString()
    }

    private fun button(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        setOnClickListener { onClick() }
    }

    private fun section(text: String) = label(text, 18f).apply {
        setPadding(0, dp(18), 0, dp(4))
        setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun label(text: String, size: Float = 16f) =
        TextView(this).apply {
            this.text = text
            textSize = size
            setPadding(0, dp(8), 0, dp(5))
        }

    private fun matchWrap() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    )

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val REQUEST_LOGIN = 1
    }
}
