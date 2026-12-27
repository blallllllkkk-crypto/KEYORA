package com.keyora.app

import android.app.Activity
import android.content.*
import android.content.res.Configuration
import android.graphics.Color
import android.inputmethodservice.InputMethodService
import android.media.AudioManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.InputType
import android.view.*
import android.view.inputmethod.*
import android.webkit.*
import android.widget.FrameLayout
import org.json.JSONObject

open class Bridge(private val c: Context) {
    var v: WebView? = null
    protected val ui = Handler(Looper.getMainLooper())
    private val p = c.getSharedPreferences("keyora", 0)
    @JavascriptInterface fun load(): String = p.getString("s", "{}")!!
    @JavascriptInterface fun save(s: String) { p.edit().putString("s", s).apply() }
    @JavascriptInterface open fun ime() = false
    @JavascriptInterface fun heavy() { ui.post { v?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) } }
    @JavascriptInterface fun dark() = (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    @JavascriptInterface fun open(url: String) {
        try { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: ActivityNotFoundException) {}
    }
    @JavascriptInterface fun feedback(vib: Boolean, snd: Boolean) { ui.post {
        if (vib) v?.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        if (snd) (c.getSystemService(Context.AUDIO_SERVICE) as AudioManager).playSoundEffect(AudioManager.FX_KEYPRESS_STANDARD, 0.5f)
    } }
}

fun web(c: Context, b: Bridge) = WebView(c).apply {
    b.v = this
    settings.javaScriptEnabled = true
    addJavascriptInterface(b, "Android")
    loadUrl("file:///android_asset/index.html")
}

class KeyoraIME : InputMethodService() {
    private var view: WebView? = null
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    override fun onCreateInputView(): View {
        val w = web(this, ImeBridge())
        view = w
        return FrameLayout(this).apply { addView(w, FrameLayout.LayoutParams(-1, dp(290))) }
    }
    override fun onEvaluateFullscreenMode() = false
    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        view?.evaluateJavascript("window.start&&start()", null)
        push()
    }
    override fun onUpdateSelection(a: Int, b: Int, c: Int, d: Int, e: Int, f: Int) {
        super.onUpdateSelection(a, b, c, d, e, f)
        push()
    }
    private fun secret(): Boolean {
        val t = currentInputEditorInfo?.inputType ?: return false
        val x = t and (InputType.TYPE_MASK_CLASS or InputType.TYPE_MASK_VARIATION)
        val txt = InputType.TYPE_CLASS_TEXT
        return x == (txt or InputType.TYPE_TEXT_VARIATION_PASSWORD) ||
            x == (txt or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) ||
            x == (txt or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD) ||
            x == (InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD)
    }
    private fun before(n: Int) = if (secret()) "" else currentInputConnection?.getTextBeforeCursor(n, 0)?.toString() ?: ""
    private fun push() { view?.evaluateJavascript("window.onText&&onText(${JSONObject.quote(before(40))})", null) }

    inner class ImeBridge : Bridge(this@KeyoraIME) {
        @JavascriptInterface override fun ime() = true
        @JavascriptInterface fun password() = secret()
        @JavascriptInterface fun type(s: String) { ui.post { currentInputConnection?.commitText(s, 1) } }
        @JavascriptInterface fun del() { ui.post { sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL) } }
        @JavascriptInterface fun enter() { ui.post { sendKeyChar('\n') } }
        @JavascriptInterface fun replace(n: Int, s: String) { ui.post {
            currentInputConnection?.deleteSurroundingText(n, 0)
            currentInputConnection?.commitText(s, 1)
        } }
        @JavascriptInterface fun edit(n: Int) { ui.post {
            val ids = intArrayOf(android.R.id.selectAll, android.R.id.copy, android.R.id.cut, android.R.id.paste)
            if (n < 4) currentInputConnection?.performContextMenuAction(ids[n])
            else if (n == 8) currentInputConnection?.performContextMenuAction(android.R.id.undo)
            else if (n > 8) sendDownUpKeyEvents(if (n == 9) KeyEvent.KEYCODE_MOVE_HOME else KeyEvent.KEYCODE_MOVE_END)
            else if (n < 6 || ((currentInputEditorInfo?.inputType ?: 0) and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0)
                sendDownUpKeyEvents(intArrayOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN)[n - 4])
        } }
        @JavascriptInterface fun clip(): String = if (secret()) "" else
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.getItemAt(0)?.coerceToText(this@KeyoraIME)?.toString() ?: ""
        @JavascriptInterface fun text(): String = if (secret()) "" else currentInputConnection?.getSelectedText(0)?.toString() ?: before(300)
        @JavascriptInterface fun action(): String {
            val o = currentInputEditorInfo?.imeOptions ?: 0
            if (o and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return ""
            return when (o and EditorInfo.IME_MASK_ACTION) {
                EditorInfo.IME_ACTION_SEARCH -> "search"
                EditorInfo.IME_ACTION_SEND -> "send"
                EditorInfo.IME_ACTION_GO -> "go"
                EditorInfo.IME_ACTION_NEXT -> "next"
                EditorInfo.IME_ACTION_DONE -> "done"
                else -> ""
            }
        }
        @JavascriptInterface fun chrome(hex: String) { ui.post {
            val win = window?.window
            if (win != null) {
                val col = Color.parseColor(hex)
                win.navigationBarColor = col
                if (Build.VERSION.SDK_INT >= 26) win.decorView.systemUiVisibility =
                    if (Color.luminance(col) > 0.5f) View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
            }
        } }
        @JavascriptInterface fun kind(): String {
            val t = currentInputEditorInfo?.inputType ?: 0
            if ((t and InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_TEXT) return ""
            val x = t and InputType.TYPE_MASK_VARIATION
            if (x == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || x == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS) return "email"
            return if (x == InputType.TYPE_TEXT_VARIATION_URI) "url" else ""
        }
        @JavascriptInterface fun all(): String = if (secret()) "" else (currentInputConnection?.getTextBeforeCursor(20000, 0)?.toString() ?: "") + (currentInputConnection?.getTextAfterCursor(20000, 0) ?: "")
        @JavascriptInterface fun sel(): String = if (secret()) "" else currentInputConnection?.getSelectedText(0)?.toString() ?: ""
        @JavascriptInterface fun battery(): Int = (getSystemService(Context.BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        @JavascriptInterface fun incognito() = ((currentInputEditorInfo?.imeOptions ?: 0) and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0
        @JavascriptInterface fun height(h: Int) { ui.post { view?.let { w -> w.layoutParams = w.layoutParams.also { it.height = dp(h) } } } }
        @JavascriptInterface fun settings() { startActivity(Intent(this@KeyoraIME, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}

class AppBridge(private val a: Activity) : Bridge(a) {
    @JavascriptInterface fun enable() { a.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
    @JavascriptInterface fun pick() { ui.post { (a.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker() } }
}

class MainActivity : Activity() {
    private var files: ValueCallback<Array<Uri>>? = null
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val w = web(this, AppBridge(this))
        w.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(view: WebView, cb: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                files = cb
                startActivityForResult(params.createIntent(), 1)
                return true
            }
        }
        setContentView(w)
    }
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        files?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data))
        files = null
    }
}
