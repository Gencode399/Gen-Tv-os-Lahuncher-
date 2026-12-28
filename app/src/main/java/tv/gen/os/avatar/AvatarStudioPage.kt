package tv.gen.os.avatar

import android.annotation.SuppressLint
import android.view.Gravity
import android.widget.FrameLayout
import tv.gen.os.R
import tv.gen.os.core.Core
import tv.gen.os.core.Os
import tv.gen.os.core.fill
import tv.gen.os.core.label
import tv.gen.os.core.place
import tv.gen.os.core.u
import tv.gen.os.core.white
import tv.gen.os.glass.GlassPanel
import tv.gen.os.ui.Page
import tv.gen.os.ui.PillList
import tv.gen.os.ui.PillRow
import tv.gen.os.ui.Shade
import tv.gen.os.ui.Stage
import tv.gen.os.ui.den
import tv.gen.os.ui.focusable
import tv.gen.os.ui.glyph
import tv.gen.os.ui.lines
import tv.gen.os.core.Spring

/** Original procedural 3D avatar creator. It has no camera, gallery or biometric input. */
@SuppressLint("ViewConstructor")
class AvatarStudioPage(stage: Stage, private val profileId: String) : Page(stage) {
    private val ground = den(0.70f)
    private val profile = Os.profiles.all.firstOrNull { it.id == profileId } ?: Os.profiles.current
    private var draft = profile.avatar.normalized()
    private val preview = AvatarGLView(context).apply {
        setAvatar(draft)
        contentDescription = context.getString(R.string.avatar_preview)
    }
    private val list = PillList(context)

    private inner class Option(
        val title: Int,
        val labels: IntArray,
        val count: Int,
        val get: (AvatarConfig) -> Int,
        val set: (AvatarConfig, Int) -> AvatarConfig,
    ) {
        lateinit var row: PillRow
        fun refresh() {
            if (::row.isInitialized) row.value = context.getString(labels[get(draft).coerceIn(0, labels.lastIndex)])
        }
        fun build(): PillRow {
            require(labels.size == count)
            row = PillRow(context, context.getString(title), chevron = true) {
                draft = set(draft, (get(draft) + 1) % count).normalized()
                preview.setAvatar(draft)
                refresh()
            }
            refresh()
            return row
        }
    }

    private val options = listOf(
        Option(R.string.avatar_skin, intArrayOf(
            R.string.avatar_skin_0, R.string.avatar_skin_1, R.string.avatar_skin_2,
            R.string.avatar_skin_3, R.string.avatar_skin_4, R.string.avatar_skin_5,
        ), AvatarConfig.SKINS, { it.skin }, { c, v -> c.copy(skin = v) }),
        Option(R.string.avatar_hair, intArrayOf(
            R.string.avatar_hair_0, R.string.avatar_hair_1, R.string.avatar_hair_2, R.string.avatar_hair_3, R.string.avatar_hair_4,
        ), AvatarConfig.HAIRS, { it.hair }, { c, v -> c.copy(hair = v) }),
        Option(R.string.avatar_hair_color, intArrayOf(
            R.string.avatar_hair_color_0, R.string.avatar_hair_color_1, R.string.avatar_hair_color_2,
            R.string.avatar_hair_color_3, R.string.avatar_hair_color_4,
        ), AvatarConfig.HAIR_COLORS, { it.hairColor }, { c, v -> c.copy(hairColor = v) }),
        Option(R.string.avatar_eyes, intArrayOf(
            R.string.avatar_eyes_0, R.string.avatar_eyes_1, R.string.avatar_eyes_2, R.string.avatar_eyes_3,
        ), AvatarConfig.EYES, { it.eyes }, { c, v -> c.copy(eyes = v) }),
        Option(R.string.avatar_outfit, intArrayOf(
            R.string.avatar_outfit_0, R.string.avatar_outfit_1, R.string.avatar_outfit_2,
            R.string.avatar_outfit_3, R.string.avatar_outfit_4,
        ), AvatarConfig.OUTFITS, { it.outfit }, { c, v -> c.copy(outfit = v) }),
        Option(R.string.avatar_accessory, intArrayOf(
            R.string.avatar_accessory_0, R.string.avatar_accessory_1, R.string.avatar_accessory_2,
        ), AvatarConfig.ACCESSORIES, { it.accessory }, { c, v -> c.copy(accessory = v) }),
        Option(R.string.avatar_background, intArrayOf(
            R.string.avatar_background_0, R.string.avatar_background_1, R.string.avatar_background_2,
            R.string.avatar_background_3, R.string.avatar_background_4,
        ), AvatarConfig.BACKGROUNDS, { it.background }, { c, v -> c.copy(background = v) }),
    )

    init {
        fill(Shade(context, 0.74f, 0.82f, 0.58f))
        place(context.label(context.getString(R.string.avatar_studio) + " · " + profile.name, 52, 750), 72, 38, 1650, 72)
        place(context.label(context.getString(R.string.avatar_studio_note), 24, 500, white(0.68f)).lines(2), 76, 116, 1690, 64)

        val previewPanel = GlassPanel(context, ground, 44).apply {
            tint = 0x38101216
            blur = 20.u
            floats = true
        }
        place(previewPanel, 72, 196, 900, 804 + tv.gen.os.core.Ui.below)
        previewPanel.place(preview, 30, 30, 840, 648)
        val live = context.label(context.getString(R.string.avatar_live_note), 23, 550, white(0.70f)).lines(2).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        }
        previewPanel.place(live, 60, 704, 780, 64)

        val controls = GlassPanel(context, ground, 44).apply {
            tint = 0x48101216
            blur = 18.u
            floats = true
        }
        place(controls, 1000, 196, 848, 804 + tv.gen.os.core.Ui.below)
        controls.addView(list, FrameLayout.LayoutParams(-1, -1))
        options.forEach { option -> list.row(option.build(), 64, 10) }
        list.row(PillRow(context, context.getString(R.string.avatar_random), icon = context.glyph(R.drawable.ic_arrow_clockwise)) {
            draft = AvatarConfig.random(System.nanoTime())
            preview.setAvatar(draft)
            options.forEach { it.refresh() }
        }, 64, 10)
        list.row(PillRow(context, context.getString(R.string.reset), icon = context.glyph(R.drawable.ic_arrow_clockwise)) {
            draft = AvatarConfig()
            preview.setAvatar(draft)
            options.forEach { it.refresh() }
        }, 64, 10)
        list.row(PillRow(context, context.getString(R.string.avatar_save), icon = context.glyph(R.drawable.ic_check), chevron = true) {
            val current = Os.profiles.all.firstOrNull { it.id == profileId }
            if (current != null) Os.profiles.put(current.copy(avatar = draft.normalized()))
            stage.toast(context.getString(R.string.avatar_saved))
            stage.pop()
        }, 64, 4)
    }

    override fun focusFirst() {
        if (stage.isTop(this)) options.first().row.requestFocus()
    }

    override fun gone() = Core.deaf(this)
}
