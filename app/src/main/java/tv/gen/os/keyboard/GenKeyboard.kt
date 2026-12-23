package tv.gen.os.keyboard

import android.graphics.Bitmap
import android.graphics.Region
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import tv.gen.os.HomeActivity
import tv.gen.os.R
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import tv.gen.os.core.Touch
import tv.gen.os.core.Ui
import tv.gen.os.system.GenAccessibilityService

/**
 * Gen Keyboard, a system keyboard for every app. It floats, works with the remote, a finger or a
 * phone, and stores nothing: what is typed goes straight to the app that asked for it.
 */
class GenKeyboard : InputMethodService(), Typist {
    private var deck: Deck? = null
    private var kind = Kind.TEXT
    private var secret = false
    private var editor: EditorInfo? = null

    /** Counts openings, so a late picture cannot reach the next one. */
    private var turn = 0

    override fun onCreate() {
        super.onCreate()
        Ui.measure(this)
        window.window?.apply {
            // Not null: Android would take a window without a background for an opaque one.
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
            setFormat(android.graphics.PixelFormat.TRANSLUCENT)
            // The strip with Android's own buttons below it on phones.
            navigationBarColor = 0
            if (Build.VERSION.SDK_INT >= 29) isNavigationBarContrastEnforced = false
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        }
    }

    override fun onConfigurationChanged(c: android.content.res.Configuration) {
        Ui.measure(this)
        deck = null
        super.onConfigurationChanged(c) // Asks for a new view.
    }

    override fun onCreateInputView(): View = Deck(Os.localized(this)).also {
        deck = it
        // The whole screen, so there is room for everything; see onComputeInsets for what is ours.
        it.minimumHeight = resources.displayMetrics.heightPixels
    }

    override fun onEvaluateFullscreenMode() = false

    /** Many remotes and air mice call themselves keyboards; on a TV that must not hide this one. */
    override fun onEvaluateInputViewShown() = super.onEvaluateInputViewShown() || !Touch.only

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        val d = deck ?: return
        if (restarting && editor?.fieldId == info.fieldId && editor?.inputType == info.inputType && d.childCount > 1) return refresh()
        editor = info
        val type = info.inputType
        val variation = type and InputType.TYPE_MASK_VARIATION
        val text = type and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT
        kind = when {
            type and InputType.TYPE_MASK_CLASS in listOf(InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE, InputType.TYPE_CLASS_DATETIME) -> Kind.NUMBER
            !text -> Kind.TEXT
            variation in listOf(InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS) -> Kind.EMAIL
            variation == InputType.TYPE_TEXT_VARIATION_URI -> Kind.WEB
            variation in listOf(InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) -> Kind.PASSWORD
            else -> Kind.TEXT
        }
        secret = (text && variation in listOf(InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) ||
            (type and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
        // Apps can ask for a side, as they do with Google's keyboard on TVs.
        val side = Regex("horizontalAlignment=(\\w+)").find(info.privateImeOptions.orEmpty())?.groupValues?.get(1)?.takeIf { it in listOf("left", "center", "right") }
        d.open(kind, Os.store[Prefs.keyLayout] == "line", side ?: Os.store[Prefs.keyPlace], action(info), secret, this)
        refresh()
        val now = ++turn
        fun ready(b: Bitmap?) {
            if (now != turn || deck !== d) return
            d.reveal(b)
            if (Build.VERSION.SDK_INT >= 30) {
                val dark = android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                window.window?.insetsController?.setSystemBarsAppearance(if (d.bright > 0.55f) dark else 0, dark)
            }
        }
        // Once it is on the screen the keyboard would only see itself, so one picture has to do.
        if (d.pictured) return d.reveal(null)
        if (!behind(info) { ready(it) }) return ready(null)
        // Typing must not wait for the glass.
        Os.main.postDelayed({ ready(null) }, 350)
    }

    /** One still of what lies behind, for the glass. Kept in memory while the keyboard is open. */
    private fun behind(info: EditorInfo, got: (Bitmap?) -> Unit): Boolean {
        if (info.packageName == packageName) return HomeActivity.picture(got)
        return Build.VERSION.SDK_INT >= 30 && GenAccessibilityService.picture { got(it) }
    }

    private fun action(info: EditorInfo): Action {
        val c = deck!!.context
        info.actionLabel?.takeIf { it.isNotEmpty() }?.let { return Action(it.toString(), 0) }
        val enter = Action(c.getString(R.string.key_enter), R.drawable.ic_arrow_elbow_down_left)
        if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return enter
        return when (info.imeOptions and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_SEARCH -> Action(c.getString(R.string.search), R.drawable.ic_magnifying_glass_bold)
            EditorInfo.IME_ACTION_GO -> Action(c.getString(R.string.key_go), 0)
            EditorInfo.IME_ACTION_SEND -> Action(c.getString(R.string.key_send), 0)
            EditorInfo.IME_ACTION_NEXT -> Action(c.getString(R.string.key_next), 0)
            EditorInfo.IME_ACTION_DONE -> Action(c.getString(R.string.done), 0)
            else -> enter
        }
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        turn++
        editor = null
        deck?.forget()
    }

    override fun onComputeInsets(out: Insets) {
        super.onComputeInsets(out)
        val d = deck ?: return
        // On a TV it floats and the app keeps its layout. On a phone the app makes room for it.
        val edge = if (Touch.only) d.edge else d.height
        // Android may ask for sizes before the first layout.
        if (d.height == 0) return
        out.contentTopInsets = edge
        out.visibleTopInsets = edge
        out.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
        d.touchable(region)
        d.getLocationInWindow(at)
        region.translate(at[0], at[1])
        out.touchableRegion.set(region)
    }

    private val region = Region()
    private val at = IntArray(2)

    override fun onUpdateSelection(a: Int, b: Int, c: Int, d: Int, e: Int, f: Int) {
        super.onUpdateSelection(a, b, c, d, e, f)
        refresh()
    }

    private fun refresh() {
        val ic = currentInputConnection ?: return
        deck?.text(ic.getTextBeforeCursor(200, 0)?.toString().orEmpty(), ic.getTextAfterCursor(60, 0)?.toString().orEmpty())
        deck?.caps()
    }

    // Remote -----------------------------------------------------------------------------------------

    override fun onKeyDown(code: Int, e: KeyEvent) = (isInputViewShown && deck?.key(e) == true) || super.onKeyDown(code, e)
    override fun onKeyUp(code: Int, e: KeyEvent) = (isInputViewShown && deck?.key(e) == true) || super.onKeyUp(code, e)

    // Typing -----------------------------------------------------------------------------------------

    override fun type(s: String) {
        currentInputConnection?.commitText(s, 1)
    }

    override fun erase() {
        val ic = currentInputConnection ?: return
        if (!ic.getSelectedText(0).isNullOrEmpty()) {
            ic.commitText("", 1)
            return
        }
        // Whole characters: an emoji consists of two halves.
        if (!ic.deleteSurroundingTextInCodePoints(1, 0)) sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
    }

    override fun move(by: Int) {
        val ic = currentInputConnection ?: return
        // An arrow key at the end of the text would take the app's focus out of the field.
        if ((if (by < 0) ic.getTextBeforeCursor(1, 0) else ic.getTextAfterCursor(1, 0)).isNullOrEmpty()) return
        val text = ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0)
        if (text != null) {
            val to = text.startOffset + text.selectionStart + by
            ic.setSelection(to, to)
        } else sendDownUpKeyEvents(if (by < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT)
    }

    override fun act() {
        val info = editor ?: return
        val ic = currentInputConnection ?: return
        val wanted = if (info.actionLabel.isNullOrEmpty()) info.imeOptions and EditorInfo.IME_MASK_ACTION else info.actionId
        val plain = info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0 || wanted == EditorInfo.IME_ACTION_NONE || wanted == EditorInfo.IME_ACTION_UNSPECIFIED
        if (!plain) ic.performEditorAction(wanted)
        else if (info.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0) ic.commitText("\n", 1)
        else sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
    }

    override fun capital(): Boolean {
        val type = editor?.inputType ?: return false
        return currentInputConnection?.getCursorCapsMode(type).let { it != null && it != 0 }
    }

    override fun phone(key: View) {
        deck?.phone(editor?.hintText?.toString()?.takeIf { it.isNotEmpty() } ?: editor?.label?.toString().orEmpty())
    }

    override fun more(key: View, choices: List<String>, pick: (String) -> Unit) {
        deck?.more(key, choices, pick)
    }
}
