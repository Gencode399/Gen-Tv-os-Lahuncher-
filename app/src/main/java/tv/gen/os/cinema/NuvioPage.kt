package tv.gen.os.cinema

import android.annotation.SuppressLint
import android.view.Gravity
import android.view.View
import tv.gen.os.R
import tv.gen.os.core.Os
import tv.gen.os.core.Ui
import tv.gen.os.core.fill
import tv.gen.os.core.label
import tv.gen.os.core.place
import tv.gen.os.core.white
import tv.gen.os.glass.GlassScene
import tv.gen.os.home.Art
import tv.gen.os.home.Backdrop
import tv.gen.os.home.Face
import tv.gen.os.ui.Avatar
import tv.gen.os.ui.Page
import tv.gen.os.ui.PinPage
import tv.gen.os.ui.Stage

/** Whose Nuvio is it? The people of the account, as they stand in Nuvio itself. */
@SuppressLint("ViewConstructor")
class PeoplePage(stage: Stage, private val people: List<Nuvio.Person>) : Page(stage) {
    override val lift get() = 0.5f
    private val faces = ArrayList<View>()

    init {
        clipChildren = false
        val ground = GlassScene(context)
        ground.fill(Backdrop(context).apply {
            scene = ground
            melt = 1f
            dim = 0.5f
            show("w") { Art.wallpaper(context, Art.current()) }
        })
        fill(ground)
        place(context.label(context.getString(R.string.nuvio_who), 60, 700).apply { gravity = Gravity.CENTER_HORIZONTAL }, 260, 200, 1400, 90)
        place(context.label(context.getString(R.string.nuvio_who_note), 28, 450, white(0.7f)).apply { gravity = Gravity.CENTER_HORIZONTAL }, 360, 300, 1200, 80)
        val shown = people.take(7)
        val start = 960 - (shown.size * 250 - 40) / 2
        shown.forEachIndexed { i, p ->
            val name = p.name.ifEmpty { context.getString(R.string.nuvio_person, p.index) }
            faces += place(Face(context, name, Avatar(context, name.take(1).uppercase(), p.color), p.locked) { pick(p) }, start + i * 250, 440, 210, 320)
        }
    }

    private fun pick(p: Nuvio.Person) {
        if (!p.locked) return choose(p)
        // Nuvio's server checks the PIN, so the answer takes a moment.
        stage.push(PinPage(stage, context.getString(R.string.nuvio_pin, p.name)) { pin, answer ->
            Os.async({ Nuvio.unlock(p, pin) }) { r ->
                if (r.getOrDefault(false)) {
                    stage.pop()
                    choose(p)
                } else {
                    if (r.isFailure) stage.toast(context.getString(R.string.cinema_offline))
                    answer(false)
                }
            }
        })
    }

    private fun choose(p: Nuvio.Person) {
        Nuvio.choose(p)
        stage.pop()
        bring(stage)
    }

    override fun focusFirst() {
        faces.getOrNull(people.indexOfFirst { it.index == Os.store[tv.gen.os.core.Prefs.nuvioPerson] }.coerceAtLeast(0))?.requestFocus()
    }

    companion object {
        /** After the sign-in: straight on for one person, a choice for more. */
        fun open(stage: Stage, people: List<Nuvio.Person>) {
            val only = people.singleOrNull()
            if (people.isEmpty() || only != null && !only.locked) {
                Nuvio.choose(only ?: Nuvio.Person(1, "", 0, locked = false, sharesAddons = false, sharesPlugins = false))
                bring(stage)
            } else stage.push(PeoplePage(stage, people))
        }

        /** Fetches the account and says what came. */
        fun bring(stage: Stage) {
            val c = stage.context
            stage.toast(c.getString(R.string.nuvio_syncing))
            Nuvio.sync { r ->
                r ?: return@sync
                r.onSuccess {
                    stage.toast(c.getString(R.string.nuvio_synced, it.addons, it.plugins) + if (it.foreign > 0) " " + c.getString(R.string.nuvio_foreign, it.foreign) else "")
                    stage.changed()
                }
                r.onFailure { stage.toast(c.getString(if (it is Nuvio.SignedOut) R.string.nuvio_expired else R.string.cinema_offline)) }
            }
        }
    }
}
