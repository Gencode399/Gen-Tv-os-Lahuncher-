package tv.gen.os.keyboard

import android.annotation.SuppressLint
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import tv.gen.os.R
import tv.gen.os.core.Ui
import tv.gen.os.core.fill
import tv.gen.os.core.label
import tv.gen.os.core.place
import tv.gen.os.core.u
import tv.gen.os.core.ui
import tv.gen.os.core.white
import tv.gen.os.glass.GlassPanel
import tv.gen.os.glass.GlassScene
import tv.gen.os.home.Art
import tv.gen.os.home.Backdrop
import tv.gen.os.ui.Page
import tv.gen.os.ui.Stage

/** Real text fields, as any other app has them, to try whichever keyboard is chosen. */
@SuppressLint("ViewConstructor")
class TryPage(stage: Stage) : Page(stage) {
    private val ground = GlassScene(context)
    private val fields = ArrayList<EditText>()

    init {
        clipChildren = false
        val back = Backdrop(context).apply { scene = ground }
        back.show("w") { Art.wallpaper(context, Art.current()) }
        ground.fill(back)
        fill(ground)
        place(context.label(context.getString(R.string.keyboard_try), 54, 700), 460, 48, 1000, 76)
        field(146, R.string.try_text, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, EditorInfo.IME_ACTION_NEXT)
        field(242, R.string.try_email, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, EditorInfo.IME_ACTION_NEXT)
        field(338, R.string.try_password, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, EditorInfo.IME_ACTION_DONE)
    }

    private fun field(y: Int, name: Int, type: Int, action: Int) {
        val box = GlassPanel(context, ground, 41).apply {
            tint = white(0.08f)
            blur = 14.u
            chill = 0.6f
        }
        val e = EditText(context).apply {
            hint = context.getString(name)
            inputType = type
            imeOptions = action
            typeface = Ui.face(context, 550)
            background = null
            includeFontPadding = false
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 34.u)
            setTextColor(-1)
            setHintTextColor(white(0.5f))
            setPadding(40.ui, 0, 40.ui, 0)
            isSingleLine = true
            isFocusableInTouchMode = true
            defaultFocusHighlightEnabled = false
            setOnFocusChangeListener { _, has -> box.apply { tint = white(if (has) 0.26f else 0.08f) }.stale() }
        }
        box.fill(e)
        place(box, 460, y, 1000, 82)
        fields += e
    }

    override fun focusFirst() {
        val e = fields.first()
        e.requestFocus()
        // The page has to be there first, so the glass of the keyboard has something to show.
        postDelayed({ if (stage.isTop(this)) context.getSystemService(InputMethodManager::class.java).showSoftInput(e, 0) }, 700)
    }

    override fun gone() {
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
    }
}
