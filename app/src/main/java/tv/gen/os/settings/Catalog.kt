package tv.gen.os.settings

import android.content.Context
import android.os.Build
import tv.gen.os.HomeActivity
import tv.gen.os.R
import tv.gen.os.avatar.AvatarStudioPage
import tv.gen.os.cinema.Accounts
import tv.gen.os.cinema.Addon
import tv.gen.os.cinema.Captions
import tv.gen.os.ai.Ai
import tv.gen.os.cinema.Cinema
import tv.gen.os.cinema.Http
import tv.gen.os.cinema.LinkPage
import tv.gen.os.cinema.MediaServer
import tv.gen.os.cinema.Nuvio
import tv.gen.os.cinema.PeoplePage
import tv.gen.os.cinema.Plugins
import tv.gen.os.cinema.Repo
import tv.gen.os.control.SystemControls
import tv.gen.os.core.Core
import tv.gen.os.core.Os
import tv.gen.os.core.Pref
import tv.gen.os.core.Prefs
import tv.gen.os.core.Profile
import tv.gen.os.core.Profiles
import tv.gen.os.glass.Engine
import tv.gen.os.glass.Glass
import tv.gen.os.glass.Tier
import tv.gen.os.home.Art
import tv.gen.os.home.Saver
import tv.gen.os.projectivy.ProjectivyIconPack
import tv.gen.os.projectivy.ProjectivyIconPacks
import tv.gen.os.projectivy.ProjectivyProvider
import tv.gen.os.projectivy.ProjectivyWallpaper
import tv.gen.os.projectivy.ProjectivyWallpapers
import tv.gen.os.setup.Access
import tv.gen.os.setup.AccessPage
import tv.gen.os.widgets.WidgetSpec
import tv.gen.os.widgets.WidgetStore
import tv.gen.os.system.PinVault
import tv.gen.os.ui.PinPage
import tv.gen.os.ui.Stage
import tv.gen.os.ui.TextPage
import java.util.Locale

/** Every settings screen of Gen TV OS. */
class Catalog(private val stage: Stage) {
    private val ctx: Context = stage.context
    private val store = Os.store
    private fun s(id: Int, vararg a: Any): String = if (a.isEmpty()) ctx.getString(id) else ctx.getString(id, *a)

    fun section(name: String): Screen? = when (name) {
        "accessibility" -> accessibility()
        "control" -> control()
        "glass" -> glass()
        "look" -> look()
        "home" -> home()
        "saver" -> saver()
        "icons" -> icons()
        "wallpaper" -> wallpapers()
        "profiles" -> profiles()
        "general" -> general()
        "cinema" -> cinema()
        "keyboard" -> keyboard()
        "core" -> core()
        "captions" -> captions()
        "widgets" -> widgets()
        "ai" -> ai()
        "restrictions" -> profile(Os.profiles.current.id)
        else -> null
    }

    fun root() = Screen(s(R.string.settings)) {
        buildList {
            add(Row.Link(s(R.string.general)) { general() })
            add(Row.Link(s(R.string.profiles)) { profiles() })
            add(Row.Link(s(R.string.appearance)) { look() })
            add(Row.Link(s(R.string.home_screen)) { home() })
            add(Row.Link(s(R.string.widgets)) { widgets() })
            add(Row.Link(s(R.string.ai_title)) { ai() })
            add(Row.Link(s(R.string.control_center)) { control() })
            add(Row.Link(s(R.string.video_audio)) { media() })
            add(Row.Link(s(R.string.gen_dream)) { saver() })
            add(Row.Link(s(R.string.accessibility)) { accessibility() })
            add(Row.Link(s(R.string.apps)) { apps() })
            if (Os.profiles.current.cinema) add(Row.Link(s(R.string.cinema)) { cinema() })
            add(Row.Act(s(R.string.access), if (Access.complete(ctx)) s(R.string.on) else "", s(R.string.access_note), chevron = true) { stage.push(AccessPage(stage)) })
            add(Row.Act(s(R.string.remotes), chevron = true, note = s(R.string.opens_system)) { system(SystemControls.openBluetooth(ctx)) })
            add(Row.Act(s(R.string.network), SystemControls.network(ctx).second, s(R.string.opens_system), chevron = true) { system(SystemControls.openWifi(ctx)) })
            add(Row.Act(s(R.string.system), chevron = true, note = s(R.string.opens_system)) { system(SystemControls.openSystem(ctx)) })
        }
    }

    private fun system(opened: Boolean) {
        if (!opened) stage.toast(s(R.string.not_supported))
    }

    private fun <T : Any> choice(title: Int, pref: Pref<T>, note: String = "", options: List<Pair<T, String>>, show: Show = Show.ICON, icon: Int = 0, then: () -> Unit = {}) =
        Row.Link(s(title), options.firstOrNull { it.first == store[pref] }?.second.orEmpty(), note) {
            Screen(s(title), icon, note, show) {
                options.map { (v, name) ->
                    Row.Pick(name, store[pref] == v) {
                        store[pref] = v
                        then()
                    }
                }
            }
        }

    // General ------------------------------------------------------------------------------------

    private fun general() = Screen(s(R.string.general), R.drawable.ic_gear_six_fill) {
        listOf(
            Row.Link(s(R.string.about)) { about() },
            Row.Link(s(R.string.core), "${Core.services.count { it.phase == Core.Phase.RUNNING }}/${Core.services.size}", s(R.string.core_note)) { core() },
            Row.Act(s(R.string.device_name), store[Prefs.deviceName], chevron = true) {
                stage.push(TextPage(stage, s(R.string.device_name), store[Prefs.deviceName]) { store[Prefs.deviceName] = it })
            },
            Row.Link(s(R.string.language), languageName(store[Prefs.language])) { language() },
            Row.Link(s(R.string.keyboard)) { keyboard() },
            Row.Toggle(s(R.string.clock_24), Prefs.clock24),
            Row.Toggle(s(R.string.ui_sounds), Prefs.sounds),
            Row.Header(s(R.string.software)),
            Row.Act(s(R.string.update), Updater.version(ctx), s(R.string.update_note)) { checkUpdate() },
            Row.Act(s(R.string.default_home), if (SystemControls.isDefaultHome(ctx)) s(R.string.on) else s(R.string.off), s(R.string.default_home_note), chevron = true) {
                stage.chooseHome()
            },
            Row.Toggle(s(R.string.home_key), Prefs.homeButton, s(R.string.home_key_note)),
            Row.Header(s(R.string.reset)),
            Row.Act(s(R.string.restart_ui)) { stage.recreate() },
            Row.Act(s(R.string.reset_all), note = s(R.string.reset_note), destructive = true) {
                asOwner {
                    stage.dialog(s(R.string.reset_all), s(R.string.reset_note), s(R.string.reset) to {
                        store.wipe()
                        HomeActivity.restartProcess(ctx)
                    }, s(R.string.cancel) to {})
                }
            },
        )
    }

    /** Android keeps the last word: turning a keyboard on and choosing it both happen in its own screens. */
    private fun widgetLabel(kind: String): Int = when (kind) {
        "clock" -> R.string.widget_clock
        "weather" -> R.string.widget_weather
        "continue" -> R.string.continue_watching
        "photos" -> R.string.widget_photos
        "rss" -> R.string.widget_news
        "stat" -> R.string.widget_stat
        else -> R.string.widget_custom
    }

    private fun addWidget(spec: WidgetSpec) {
        WidgetStore.add(spec)
        stage.toast(s(R.string.widget_added))
        stage.renew()
    }

    /** The weather widget's city, resolved to coordinates by the free Open-Meteo geocoder. */
    private fun addWeather(city: String) {
        val name = city.trim().ifEmpty { "Istanbul" }
        Os.async({
            val q = java.net.URLEncoder.encode(name, "UTF-8")
            val o = org.json.JSONObject(Http.get("https://geocoding-api.open-meteo.com/v1/search?name=$q&count=1"))
            val hit = org.json.JSONArray(o.optString("results").ifEmpty { "[]" }).optJSONObject(0)
                ?: o.optJSONArray("results")?.optJSONObject(0)
                ?: throw java.io.IOException(name)
            Triple(hit.optString("name").ifEmpty { name }, hit.optDouble("latitude"), hit.optDouble("longitude"))
        }) { r ->
            val (label, lat, lon) = r.getOrNull() ?: Triple(name, 41.0082, 28.9784)
            addWidget(WidgetSpec(WidgetSpec.freshId(), "weather", title = label, city = label, lat = lat, lon = lon))
        }
    }

    private fun generateFromTv(prompt: String) {
        if (prompt.isBlank()) return
        if (!Ai.config(ctx).ready) {
            stage.dialog(s(R.string.ai_title), s(R.string.ai_unconfigured), s(R.string.done) to {})
            return
        }
        stage.toast(s(R.string.phone_ai_generating))
        Ai.generateWidget(ctx, prompt, null) { r ->
            r.onSuccess { spec -> addWidget(spec) }
            r.onFailure {
                stage.dialog(s(R.string.ai_title), s(R.string.phone_ai_failed, (it.message ?: "").take(200)), s(R.string.done) to {})
            }
        }
    }

    /** Widgets: the shelf on the Home Screen, everything it can hold, and the AI that builds more. */
    private fun widgets() = Screen(s(R.string.widgets), R.drawable.ic_squares_four_fill, s(R.string.widgets_note)) {
        buildList {
            add(Row.Toggle(s(R.string.widgets_on), Prefs.widgetsOn))
            add(Row.Header(s(R.string.widgets_current)))
            val current = WidgetStore.all()
            if (current.isEmpty()) add(Row.Act(s(R.string.widgets_empty), note = s(R.string.widgets_empty_note)) {})
            current.forEach { w ->
                add(Row.Act(w.title.ifEmpty { s(widgetLabel(w.kind)) }, s(widgetLabel(w.kind))) {
                    stage.dialog(s(R.string.widget_remove), s(R.string.widget_remove_note),
                        s(R.string.delete) to { WidgetStore.remove(w.id); stage.renew() },
                        s(R.string.cancel) to {})
                })
            }
            add(Row.Header(s(R.string.widgets_add)))
            add(Row.Act(s(R.string.widget_clock)) { addWidget(WidgetSpec(WidgetSpec.freshId(), "clock")) })
            add(Row.Act(s(R.string.widget_weather), note = s(R.string.widget_city), chevron = true) {
                stage.push(TextPage(stage, s(R.string.widget_city), "Istanbul", 60) { addWeather(it) })
            })
            add(Row.Act(s(R.string.continue_watching)) { addWidget(WidgetSpec(WidgetSpec.freshId(), "continue")) })
            add(Row.Act(s(R.string.widget_photos), chevron = true) {
                stage.push(TextPage(stage, s(R.string.widget_image_url), "", 2048) { url ->
                    if (url.isNotBlank()) addWidget(WidgetSpec(WidgetSpec.freshId(), "photos", images = listOf(url)))
                })
            })
            add(Row.Act(s(R.string.widget_news), chevron = true) {
                stage.push(TextPage(stage, s(R.string.widget_feed_url), "", 2048) { url ->
                    if (url.isNotBlank()) addWidget(WidgetSpec(WidgetSpec.freshId(), "rss", dataUrl = url))
                })
            })
            add(Row.Act(s(R.string.widget_stat)) { addWidget(WidgetSpec(WidgetSpec.freshId(), "stat")) })
            add(Row.Header(s(R.string.ai_title)))
            add(Row.Act(s(R.string.ai_generate), note = s(R.string.ai_prompt), chevron = true) {
                stage.push(TextPage(stage, s(R.string.ai_prompt), "", 400) { generateFromTv(it) })
            })
        }
    }

    /** Artificial Intelligence: the provider this device asks, and the test that it answers. */
    private fun ai() = Screen(s(R.string.ai_title), R.drawable.ic_cpu_fill, s(R.string.ai_note)) {
        buildList {
            val cfg = Ai.config(ctx)
            add(Row.Act(s(R.string.ai_base_url), cfg.baseUrl.ifEmpty { "—" }, chevron = true) {
                stage.push(TextPage(stage, s(R.string.ai_base_url), cfg.baseUrl, 300) {
                    Ai.save(ctx, Ai.config(ctx).copy(baseUrl = it)); stage.toast(s(R.string.ai_saved))
                })
            })
            add(Row.Act(s(R.string.ai_model), cfg.model.ifEmpty { "—" }, chevron = true) {
                stage.push(TextPage(stage, s(R.string.ai_model), cfg.model, 120) {
                    Ai.save(ctx, Ai.config(ctx).copy(model = it)); stage.toast(s(R.string.ai_saved))
                })
            })
            add(Row.Act(s(R.string.ai_key), if (cfg.key.isEmpty()) "" else "••••••", chevron = true) {
                stage.push(TextPage(stage, s(R.string.ai_key), "", 300) { key ->
                    if (key.isNotBlank()) Ai.save(ctx, Ai.config(ctx).copy(key = key.trim()))
                    stage.toast(s(R.string.ai_saved))
                })
            })
            add(Row.Act(s(R.string.ai_test)) {
                Ai.test(ctx) { r ->
                    if (r.isSuccess) {
                        stage.dialog(s(R.string.ai_title), s(R.string.ai_test_ok), s(R.string.done) to {})
                    } else {
                        stage.dialog(s(R.string.ai_title), s(R.string.ai_test_fail, (r.exceptionOrNull()?.message ?: "").take(200)), s(R.string.done) to {})
                    }
                }
            })
            add(Row.Header(s(R.string.ai_presets)))
            Ai.PRESETS.forEach { (name, base, model) ->
                add(Row.Act(name, model) {
                    Ai.save(ctx, Ai.config(ctx).copy(baseUrl = base, model = model))
                    stage.toast(s(R.string.ai_saved))
                    stage.renew()
                })
            }
        }
    }

    private fun keyboard() = Screen(s(R.string.keyboard), R.drawable.ic_keyboard_fill, s(R.string.keyboard_note)) {
        val on = SystemControls.keyboardOn(ctx)
        val (name, ours) = SystemControls.keyboard(ctx)
        buildList {
            add(Row.Act(s(R.string.keyboard_on), s(if (on) R.string.on else R.string.off), s(R.string.keyboard_on_note), chevron = true) { system(SystemControls.openKeyboards(ctx)) })
            if (on) add(Row.Act(s(R.string.keyboard_pick), name, s(R.string.keyboard_pick_note), chevron = !ours) { SystemControls.pickKeyboard(ctx) })
            add(Row.Act(s(R.string.keyboard_try), note = s(R.string.keyboard_glass_note), chevron = true) { stage.push(tv.gen.os.keyboard.TryPage(stage)) })
            add(choice(R.string.keyboard_layout, Prefs.keyLayout, s(R.string.keyboard_layout_note), listOf("grid" to s(R.string.layout_grid), "line" to s(R.string.layout_line)), icon = R.drawable.ic_keyboard_fill))
            add(choice(R.string.keyboard_place, Prefs.keyPlace, options = listOf("left" to s(R.string.left), "center" to s(R.string.center), "right" to s(R.string.right)), icon = R.drawable.ic_keyboard_fill))
        }
    }

    private fun about() = Screen(s(R.string.about)) {
        val m = ctx.resources.displayMetrics
        listOf(
            Row.Act(s(R.string.name), store[Prefs.deviceName]) {},
            Row.Act("Gen TV OS", Updater.version(ctx)) {},
            Row.Act("Android", Build.VERSION.RELEASE + " (API ${Build.VERSION.SDK_INT})") {},
            Row.Act(s(R.string.model), "${Build.MANUFACTURER} ${Build.MODEL}") {},
            Row.Act(s(R.string.resolution), "${maxOf(m.widthPixels, m.heightPixels)} x ${minOf(m.widthPixels, m.heightPixels)}") {},
            Row.Act(s(R.string.glass_engine), if (Glass.tier == Tier.LOW) s(R.string.off) else when (Glass.engine) { Engine.SHADER -> "GPU, AGSL"; Engine.MESH -> "GPU, Gen Mesh"; Engine.CPU -> "CPU, C++" }) {},
            Row.Act(s(R.string.licenses), note = "Inter (SIL OFL 1.1)\nPhosphor Icons (MIT)\nAndroid Open Source Project translations (Apache 2.0)\nAndroidX Media3 (Apache 2.0)") {},
        )
    }

    /** What runs under the surface, part by part, with the diary of the core. */
    private fun core() = Screen(s(R.string.core), R.drawable.ic_cpu_fill, s(R.string.core_note)) {
        fun phase(p: Core.Phase) = s(when (p) {
            Core.Phase.WAITING -> R.string.core_waiting
            Core.Phase.STARTING -> R.string.core_starting
            Core.Phase.RUNNING -> R.string.core_running
            Core.Phase.FAILED -> R.string.core_failed
        })
        buildList {
            Core.services.forEach { p ->
                val state = if (p.phase == Core.Phase.RUNNING) runCatching { p.state() }.getOrDefault("") else ""
                add(Row.Act(s(p.title), state.ifEmpty { phase(p.phase) }, "${phase(p.phase)}  ·  ${p.took} ms") { if (p.phase == Core.Phase.FAILED) Core.heal() })
            }
            val rt = Runtime.getRuntime()
            val used = (rt.totalMemory() - rt.freeMemory() + android.os.Debug.getNativeHeapAllocatedSize()) shr 20
            add(Row.Act(s(R.string.core_memory), "$used MB", s(R.string.core_memory_note)) {
                Core.trim(true)
                stage.renew(true)
            })
            add(Row.Act(s(R.string.core_frames), if (Glass.smooth.median > 0f) "%.0f / %.0f ms".format(Glass.smooth.median * 1000, Glass.smooth.slow * 1000) else "", s(R.string.core_frames_note)) { stage.renew(true) })
            add(Row.Header(s(R.string.core_diary)))
            Core.notes().take(20).forEach { n -> add(Row.Act(n.text, "%d:%02d".format(n.at / 60_000, n.at / 1000 % 60)) {}) }
        }
    }

    private fun language() = Screen(s(R.string.language), R.drawable.ic_globe_simple) {
        languages(ctx).map { tag ->
            Row.Pick(languageName(tag), store[Prefs.language] == tag) {
                store[Prefs.language] = tag
                Os.apps.reload()
                stage.recreate()
            }
        }
    }

    private fun languageName(tag: String) = if (tag.isEmpty()) s(R.string.automatic) else nativeName(tag)

    private fun checkUpdate() {
        stage.toast(s(R.string.update_checking))
        Updater.check(ctx) { r ->
            r.onFailure { stage.dialog(s(R.string.update), s(R.string.update_failed), s(R.string.done) to {}) }
            r.onSuccess { release ->
                if (release == null) stage.dialog(s(R.string.update), s(R.string.update_none, Updater.version(ctx)), s(R.string.done) to {})
                else stage.dialog("Gen TV OS ${release.version}", release.notes.take(400), s(R.string.update_install) to {
                    stage.toast(s(R.string.update_downloading))
                    Updater.install(ctx, release) { ok -> if (!ok) stage.toast(s(R.string.update_failed)) }
                }, s(R.string.later) to {})
            }
        }
    }

    // Profiles -----------------------------------------------------------------------------------

    /** The first profile owns the device: when it has a PIN, others need it to change permissions. */
    private fun asOwner(act: () -> Unit) = stage.asOwner(act)

    private fun profiles() = Screen(s(R.string.profiles), R.drawable.ic_users_three_fill, s(R.string.profiles_note)) {
        buildList {
            add(Row.Toggle(s(R.string.ask_profile), Prefs.askProfile, s(R.string.ask_profile_note), R.string.show, R.string.hide))
            add(Row.Header(s(R.string.current_profile)))
            val now = Os.profiles.current
            add(Row.Link(now.name) { profile(now.id) })
            val others = Os.profiles.all.filter { it.id != now.id }
            if (others.isNotEmpty()) add(Row.Header(s(R.string.other_profiles)))
            others.forEach { p -> add(Row.Link(p.name) { profile(p.id) }) }
            if (Os.profiles.all.size < 6) add(Row.Act(s(R.string.add_profile), chevron = true) {
                stage.push(TextPage(stage, s(R.string.profile_name), "") { Os.profiles.put(Os.profiles.create(it)) })
            })
        }
    }

    private fun profile(id: String): Screen {
        fun p(): Profile = Os.profiles.all.firstOrNull { it.id == id } ?: Os.profiles.current
        fun guarded(act: () -> Unit) = if (id == Os.profiles.current.id && id != Os.profiles.all.first().id) act() else asOwner(act)
        return Screen(p().name, R.drawable.ic_user_circle_fill) {
            buildList {
                add(Row.Act(s(R.string.name), p().name, chevron = true) {
                    guarded { stage.push(TextPage(stage, s(R.string.profile_name), p().name) { Os.profiles.put(p().copy(name = it)) }) }
                })
                add(Row.Act(s(R.string.color)) {
                    guarded {
                        val c = Profiles.COLORS
                        Os.profiles.put(p().copy(color = c[(c.indexOf(p().color) + 1) % c.size]))
                        stage.toast(s(R.string.color_changed))
                    }
                })
                add(Row.Act(s(R.string.avatar_studio), note = s(R.string.avatar_studio_row_note), chevron = true) {
                    guarded { stage.push(AvatarStudioPage(stage, id)) }
                })
                add(Row.Act(s(R.string.pin), if (p().locked) s(R.string.on) else s(R.string.off), s(R.string.pin_note), chevron = !p().locked) {
                    guarded { if (p().locked) removePin(p()) else newPin(p()) }
                })
                if (!p().child) add(Row.Act(s(R.string.cinema), if (p().cinema) s(R.string.allowed) else s(R.string.not_allowed), s(R.string.cinema_permission_note)) {
                    asOwner {
                        Os.profiles.put(p().copy(cinema = !p().cinema))
                        Os.apps.changed()
                        stage.toast(p().name + ": " + s(if (p().cinema) R.string.allowed else R.string.not_allowed))
                        stage.pop()
                    }
                })
                add(Row.Header(s(R.string.restrictions)))
                if (id != Os.profiles.owner.id) add(Row.Act(s(R.string.child), s(if (p().child) R.string.on else R.string.off), s(R.string.child_note)) {
                    withOwnerPin {
                        Os.profiles.put(p().copy(child = !p().child, cinema = false))
                        Os.apps.changed()
                        stage.renew(true)
                    }
                })
                add(Row.Act(s(R.string.blocked_apps), p().blocked.size.toString(), s(R.string.blocked_note), chevron = true) {
                    withOwnerPin { stage.push(SettingsPage(stage, blocked(id))) }
                })
                if (id != Os.profiles.all.first().id) add(Row.Act(s(R.string.delete_profile), destructive = true) {
                    asOwner {
                        stage.dialog(s(R.string.delete_profile), p().name, s(R.string.delete) to {
                            val active = id == Os.profiles.current.id
                            Os.profiles.remove(id)
                            if (active) stage.switchProfile(Os.profiles.current.id) else stage.pop()
                        }, s(R.string.cancel) to {})
                    }
                })
            }
        }
    }

    /** Restrictions mean nothing while anybody can lift them, so the first profile needs a PIN. */
    private fun withOwnerPin(act: () -> Unit) {
        val owner = Os.profiles.owner
        if (owner.locked) return asOwner(act)
        stage.dialog(s(R.string.restrictions), s(R.string.owner_needs_pin, owner.name), s(R.string.new_pin) to { newPin(owner) }, s(R.string.cancel) to {})
    }

    private fun blocked(id: String): Screen {
        fun p(): Profile = Os.profiles.all.firstOrNull { it.id == id } ?: Os.profiles.current
        return Screen(s(R.string.blocked_apps), R.drawable.ic_lock_simple_fill, s(R.string.blocked_note)) {
            Os.apps.all().filter { it.id != tv.gen.os.home.Apps.SETTINGS }.map { a ->
                val on = a.id in p().blocked
                Row.Pick(a.label, on) { Os.profiles.put(p().copy(blocked = if (on) p().blocked - a.id else p().blocked + a.id)) }
            }
        }
    }

    private fun removePin(p: Profile) = stage.push(PinPage(stage, s(R.string.enter_pin)) { pin ->
        p.unlocks(pin).also {
            if (it) {
                Os.profiles.put(p.copy(pin = ""))
                stage.pop()
            }
        }
    })

    private fun newPin(p: Profile) = stage.push(PinPage(stage, s(R.string.new_pin)) { first ->
        stage.pop()
        stage.push(PinPage(stage, s(R.string.repeat_pin)) { second ->
            (first == second).also {
                if (it) {
                    Os.profiles.put(p.copy(pin = PinVault.seal(second)))
                    stage.pop()
                }
            }
        })
        true
    })

    // Look and feel ------------------------------------------------------------------------------

    /** Everything about how the system looks and moves, in one place. */
    private fun look() = Screen(s(R.string.appearance), R.drawable.ic_paint_brush_fill, s(R.string.look_note)) {
        listOf(
            choice(R.string.theme, Prefs.theme, s(R.string.theme_note), listOf("dark", "light", "auto").map { it to s(Looks.theme(it)) }, icon = R.drawable.ic_moon_stars_fill) { Os.applyProfile() },
            Row.Act(s(R.string.text_size), "${store[Prefs.textSize] + 1}", s(R.string.text_size_note), chevron = true) { stage.push(TextSizePage(stage)) },
            Row.Toggle(s(R.string.bold_text), Prefs.boldText) { Os.applyProfile() },
            Row.Link(s(R.string.glass)) { glass() },
            choice(R.string.motion, Prefs.motion, s(R.string.motion_note), listOf("calm", "fluid", "playful").map { it to s(Looks.motion(it)) }, icon = R.drawable.ic_waves_fill) { Os.applyProfile() },
            Row.Header(s(R.string.home_screen)),
            Row.Link(s(R.string.wallpaper), Art.nameOf(ctx, Art.current())) { wallpapers() },
            Row.Link(s(R.string.icons)) { icons() },
            Row.Toggle(s(R.string.dock_glass), Prefs.dockGlass),
            Row.Toggle(s(R.string.show_clock), Prefs.showClock),
        )
    }

    private fun home() = Screen(s(R.string.home_screen), R.drawable.ic_house_simple_fill) {
        listOf(
            Row.Link(s(R.string.wallpaper), Art.nameOf(ctx, Art.current())) { wallpapers() },
            Row.Link(s(R.string.icons)) { icons() },
            choice(R.string.icons_per_row, Prefs.columns, options = listOf(5 to "5", 6 to "6", 7 to "7")),
            choice(R.string.top_shelf, Prefs.topShelf, s(R.string.top_shelf_note), listOf("app" to s(R.string.shelf_app), "wallpaper" to s(R.string.wallpaper))),
            Row.Toggle(s(R.string.dock_glass), Prefs.dockGlass),
            Row.Toggle(s(R.string.show_clock), Prefs.showClock),
            Row.Act(s(R.string.switcher), note = s(R.string.switcher_note)) { stage.openSwitcher() },
            Row.Link(s(R.string.hidden_apps), Os.apps.hiddenIds().size.toString()) { hiddenApps() },
            Row.Act(s(R.string.reset_layout), destructive = true) {
                store[Prefs.order] = ""
                store[Prefs.hidden] = ""
                store[Prefs.folders] = ""
                Os.apps.changed()
                stage.toast(s(R.string.done))
            },
        )
    }

    private fun wallpapers() = Screen(s(R.string.wallpaper), show = Show.WALLPAPER) {
        listOf(
            choice(R.string.change_wallpaper, Prefs.wallShuffle, s(R.string.change_wallpaper_note), listOf(
                "off" to s(R.string.never), "hour" to s(R.string.every_hour), "day" to s(R.string.every_day), "light" to s(R.string.time_of_day),
            ), Show.WALLPAPER),
            Row.Slide(s(R.string.blur), Prefs.wallBlur, 0..100, 10),
            Row.Slide(s(R.string.dim), Prefs.wallDim, 0..100, 10),
            Row.Header(s(R.string.scenes)),
        ) + Art.WALLPAPERS.map { id ->
            Row.Pick(Art.nameOf(ctx, id), Art.current() == id, shows = id) {
                store[Prefs.wallShuffle] = "off"
                store[Prefs.wallpaper] = id
            }
        }
    }

    private fun icons(): Screen {
        var selectedPack = ProjectivyIconPacks.stored(ctx)
        var loaded = false
        var loading = false
        var generation = 0
        fun load() {
            if (loaded || loading) return
            loading = true
            val request = ++generation
            // PackageManager validation belongs on a worker; the fast stored value stays visible
            // until this scan finishes and the rows are rebuilt.
            Os.async({ ProjectivyIconPacks.selected(ctx) }) { result ->
                if (request != generation) return@async
                loading = false
                loaded = true
                if (result.isSuccess) selectedPack = result.getOrNull()
                stage.changed()
            }
        }
        fun reload() {
            generation++
            loaded = false
            loading = false
            selectedPack = ProjectivyIconPacks.stored(ctx)
            load()
        }
        return Screen(s(R.string.icons), show = Show.ICONS, onResume = { reload() }) {
            if (!loaded && !loading) load()
            buildList {
                add(Row.Link(s(R.string.icon_pack), selectedPack?.name ?: s(R.string.icon_pack_none), s(R.string.icon_pack_note)) { iconPacks() })
                add(choice(R.string.icon_style, Prefs.iconStyle, options = listOf("color", "dark", "clear", "tinted").map { it to s(Looks.icon(it)) }, show = Show.ICONS))
                if (store[Prefs.iconStyle] == "tinted") add(Row.Slide(s(R.string.color), Prefs.iconTint, 0..tv.gen.os.home.AppTile.TINTS.size - 1, 1, name = { "${it + 1}" }))
                add(Row.Slide(s(R.string.corners), Prefs.iconCorner, 5..50, 3))
                add(choice(R.string.icon_names, Prefs.iconNames, options = listOf("focus" to s(R.string.when_focused), "always" to s(R.string.always), "never" to s(R.string.never)), show = Show.ICONS))
                add(Row.Header(s(R.string.focus)))
                add(choice(R.string.focus_style, Prefs.focusStyle, options = listOf("lift" to s(R.string.focus_lift), "glow" to s(R.string.focus_glow), "ring" to s(R.string.focus_ring)), show = Show.ICONS))
                add(Row.Slide(s(R.string.focus_size), Prefs.focusLift, 0..200, 20))
            }
        }
    }

    private fun iconPacks(): Screen {
        var current = ProjectivyIconPacks.stored(ctx)?.packageName.orEmpty()
        var packs = emptyList<ProjectivyIconPack>()
        var loaded = false
        var loading = false
        var failed = false
        var generation = 0
        fun load() {
            if (loaded || loading) return
            loading = true
            val request = ++generation
            Os.async({ ProjectivyIconPacks.installed(ctx) }) { result ->
                if (request != generation) return@async
                loading = false
                loaded = true
                failed = result.isFailure
                result.onSuccess { packs = it }
                if (!failed && current.isNotEmpty() && packs.none { it.packageName == current }) {
                    store[Prefs.homeIconPack] = ""
                    current = ""
                    ProjectivyIconPacks.clearCache()
                    Os.apps.reload()
                }
                stage.changed()
            }
        }
        fun reload() {
            // Invalidate an older scan before asking for a fresh list after returning to Android.
            current = ProjectivyIconPacks.stored(ctx)?.packageName.orEmpty()
            generation++
            loaded = false
            loading = false
            failed = false
            load()
        }
        return Screen(s(R.string.icon_pack), show = Show.ICONS, note = s(R.string.icon_pack_note), onResume = { reload() }) {
            if (!loaded && !loading) load()
            buildList {
                add(Row.Pick(s(R.string.icon_pack_none), current.isEmpty()) {
                    current = ""
                    store[Prefs.homeIconPack] = ""
                    ProjectivyIconPacks.clearCache()
                    Os.apps.reload()
                })
                when {
                    !loaded -> add(Row.Act(s(R.string.loading), note = s(R.string.icon_pack_note)) {})
                    failed -> add(Row.Act(s(R.string.icon_pack_empty), note = s(R.string.icon_pack_note)) {})
                    else -> {
                        packs.forEach { pack ->
                            add(Row.Pick(pack.name, current == pack.packageName) {
                                current = pack.packageName
                                store[Prefs.homeIconPack] = pack.packageName
                                ProjectivyIconPacks.clearCache(pack.packageName)
                                Os.apps.reload()
                            })
                        }
                        if (packs.isEmpty()) add(Row.Act(s(R.string.icon_pack_empty), note = s(R.string.icon_pack_note)) {})
                    }
                }
            }
        }
    }

    private fun hiddenApps() = Screen(s(R.string.hidden_apps), R.drawable.ic_eye_slash) {
        Os.apps.all().map { a ->
            val hidden = a.id in Os.apps.hiddenIds()
            Row.Pick(a.label, hidden) { if (a.id != tv.gen.os.home.Apps.SETTINGS) Os.apps.setHidden(a.id, !hidden) }
        }
    }

    private fun glass() = Screen(s(R.string.glass), R.drawable.ic_drop_half_fill, s(R.string.glass_note), Show.GLASS) {
        val names = buildList {
            add("auto" to s(R.string.automatic))
            add("low" to s(R.string.q_low))
            add("medium" to s(R.string.q_medium))
            add("high" to s(R.string.q_high))
            add("ultra" to s(R.string.q_ultra))
        }
        listOf(
            choice(R.string.quality, Prefs.quality, s(R.string.quality_note), names, Show.GLASS) {
                if (store[Prefs.quality] == "auto") store[Prefs.autoTier] = -1
                store[Prefs.engineWeak] = false
                Glass.configure()
            },
            Row.Slide(s(R.string.glass_opacity), Prefs.glassOpacity, 0..100, 5, s(R.string.glass_opacity_note)) { Glass.configure() },
            Row.Slide(s(R.string.glass_frost), Prefs.glassFrost, 0..300, 25) { Glass.configure() },
            Row.Slide(s(R.string.refraction), Prefs.refraction, 0..200, 20) { Glass.configure() },
            Row.Slide(s(R.string.glass_edge), Prefs.glassEdge, 0..200, 20) { Glass.configure() },
            Row.Act(s(R.string.glass_default)) {
                listOf(Prefs.glassOpacity, Prefs.glassFrost, Prefs.refraction, Prefs.glassEdge).forEach { store[it] = it.def }
                Glass.configure()
                stage.renew(true)
            },
        )
    }

    private fun control() = Screen(s(R.string.control_center), R.drawable.ic_sliders_horizontal_bold, s(R.string.control_note)) {
        val on = SystemControls.serviceEnabled(ctx)
        listOf(
            Row.Act(s(R.string.global_access), s(if (on) R.string.on else R.string.off), s(R.string.global_note), chevron = true) { system(SystemControls.openAccessibility(ctx)) },
            Row.Toggle(s(R.string.hold_button), Prefs.globalControl),
            choice(R.string.button, Prefs.controlKey, options = listOf("home" to s(R.string.button_home), "back" to s(R.string.button_back))),
            Row.Act(s(R.string.open_now)) { stage.openControl() },
        )
    }

    private fun accessibility() = Screen(s(R.string.accessibility), R.drawable.ic_person_arms_spread_fill) {
        listOf(
            Row.Toggle(s(R.string.reduce_motion), Prefs.reduceMotion, s(R.string.reduce_motion_note)) { Os.applyProfile() },
            Row.Toggle(s(R.string.reduce_transparency), Prefs.reduceTransparency, s(R.string.reduce_transparency_note)) { Os.applyProfile() },
            Row.Toggle(s(R.string.contrast), Prefs.contrast) { Os.applyProfile() },
            Row.Act(s(R.string.text_size), "${store[Prefs.textSize] + 1}", s(R.string.text_size_note), chevron = true) { stage.push(TextSizePage(stage)) },
            Row.Toggle(s(R.string.bold_text), Prefs.boldText) { Os.applyProfile() },
            Row.Link(s(R.string.captions)) { captions() },
            Row.Act(s(R.string.system_accessibility), chevron = true, note = s(R.string.opens_system)) { system(SystemControls.openAccessibility(ctx)) },
        )
    }

    private fun saver(): Screen {
        var providers = emptyList<ProjectivyProvider>()
        var providersLoaded = false
        var providersLoading = false
        var providersFailed = false
        var generation = 0
        fun loadProviders() {
            if (providersLoaded || providersLoading) return
            providersLoading = true
            val request = ++generation
            Os.async({ ProjectivyWallpapers.installed(ctx) }) { result ->
                if (request != generation) return@async
                providersLoading = false
                providersLoaded = true
                providersFailed = result.isFailure
                result.onSuccess {
                    providers = it
                    // Validate the saved choice against this scan and persist refreshed metadata.
                    ProjectivyWallpapers.selected(ctx, providers)
                }
                stage.changed()
            }
        }
        fun reloadProviders() {
            generation++
            providersLoaded = false
            providersLoading = false
            providersFailed = false
            loadProviders()
        }
        return Screen(s(R.string.gen_dream), note = s(R.string.saver_note), show = Show.SAVER, onResume = { reloadProviders() }) {
            if (!providersLoaded && !providersLoading) loadProviders()
            val selection = ProjectivyWallpapers.stored(ctx)
            buildList {
                add(choice(
                    R.string.saver_style,
                    Prefs.saverStyle,
                    s(R.string.saver_style_note),
                    options = listOf("scenes" to s(R.string.gen_scenes), "dog" to s(R.string.saver_dog)),
                    show = Show.SAVER,
                ))
                add(Row.Act(s(R.string.start_now)) { stage.show(Saver(ctx)) })
                add(choice(R.string.start_after, Prefs.saverAfter, options = listOf(0 to s(R.string.never), 2 to s(R.string.minutes, 2), 5 to s(R.string.minutes, 5), 10 to s(R.string.minutes, 10), 30 to s(R.string.minutes, 30))))
                add(Row.Toggle(s(R.string.show_clock), Prefs.saverClock))
                add(Row.Toggle(s(R.string.show_place), Prefs.saverPlace))
                add(Row.Toggle(s(R.string.shuffle), Prefs.saverShuffle, s(R.string.shuffle_note)))
                add(Row.Header(s(R.string.projectivy_wallpapers)))
                add(Row.Pick(s(R.string.gen_scenes), selection?.provider == null && selection?.wallpaper == null) {
                    ProjectivyWallpapers.clearSelection(ctx)
                })
                when {
                    !providersLoaded -> add(Row.Act(s(R.string.loading), note = s(R.string.projectivy_loading)) {})
                    providersFailed -> add(Row.Act(s(R.string.projectivy_empty), note = s(R.string.projectivy_unavailable)) {})
                    else -> {
                        providers.forEach { provider ->
                            val selected = selection?.provider?.id == provider.id
                            add(Row.Link(provider.name, if (selected) s(R.string.selected) else "", s(R.string.projectivy_provider_note)) { projectivyProvider(provider) })
                        }
                        if (providers.isEmpty()) add(Row.Act(s(R.string.projectivy_empty), note = s(R.string.projectivy_note)) {})
                    }
                }
                add(Row.Header(s(R.string.scenes)))
            } + Art.WALLPAPERS.map { id ->
                val on = store[Prefs.saverScenes].split(',').filter { it in Art.WALLPAPERS }.ifEmpty { Art.WALLPAPERS }
                Row.Pick(Art.nameOf(ctx, id), id in on) {
                    val now = if (id in on) on - id else on + id
                    // At least one scene stays; all of them is stored as nothing.
                    if (now.isNotEmpty()) store[Prefs.saverScenes] = if (now.size == Art.WALLPAPERS.size) "" else Art.WALLPAPERS.filter { it in now }.joinToString(",")
                }
            }
        }
    }

    /** A provider's own settings activity remains in its package; Gen only launches it. */
    private fun projectivyProvider(provider: ProjectivyProvider): Screen {
        var loaded = false
        var loading = false
        var failed = false
        var items = emptyList<ProjectivyWallpaper>()
        var generation = 0
        fun load() {
            if (loaded || loading) return
            loading = true
            val request = ++generation
            Os.async({ ProjectivyWallpapers.wallpapers(ctx, provider) }) { result ->
                if (request != generation) return@async
                loading = false
                loaded = true
                failed = result.isFailure
                items = result.getOrNull().orEmpty().filter { it.renderable }
                stage.changed()
            }
        }
        fun invalidate() {
            generation++
            loaded = false
            loading = false
            failed = false
            items = emptyList()
        }
        fun reload() {
            invalidate()
            load()
        }
        return Screen(provider.name, note = s(R.string.projectivy_provider_note), onResume = { reload() }) {
            if (!loaded && !loading) load()
            val selection = ProjectivyWallpapers.stored(ctx)
            buildList {
                val useProvider = selection?.let { it.provider?.id == provider.id && it.wallpaper == null } == true
                add(Row.Pick(s(R.string.projectivy_use_provider), useProvider) {
                    ProjectivyWallpapers.useProvider(ctx, provider)
                })
                add(Row.Header(s(R.string.projectivy_wallpaper)))
                when {
                    !loaded -> add(Row.Act(s(R.string.loading), note = s(R.string.projectivy_loading)) {})
                    items.isEmpty() -> add(Row.Act(s(R.string.projectivy_empty), note = s(if (failed) R.string.projectivy_unavailable else R.string.projectivy_empty_note)) {})
                    else -> items.forEach { wallpaper ->
                        val checked = selection?.wallpaper?.let {
                            it.provider.id == provider.id && it.uri == wallpaper.uri && it.type == wallpaper.type
                        } == true
                        add(Row.Pick(wallpaper.label, checked, wallpaper.author.orEmpty()) {
                            ProjectivyWallpapers.useWallpaper(ctx, wallpaper)
                        })
                    }
                }
                if (provider.settingsActivity != null) add(Row.Act(s(R.string.projectivy_settings), chevron = true) {
                    if (!ProjectivyWallpapers.openSettings(ctx, provider)) {
                        stage.toast(s(R.string.projectivy_unavailable))
                    } else {
                        // The provider's own screen may have changed its preferences. Invalidate
                        // any old request now; resumed() asks for a fresh list on return.
                        invalidate()
                    }
                })
            }
        }
    }

    private fun media() = Screen(s(R.string.video_audio), R.drawable.ic_television_simple_fill, s(R.string.opens_system)) {
        listOf(
            Row.Act(s(R.string.color_balance), note = s(R.string.color_balance_note), chevron = true) { stage.push(CalibrationPage(stage)) },
            Row.Act(s(R.string.display), chevron = true) { system(SystemControls.openDisplay(ctx)) },
            Row.Act(s(R.string.audio), chevron = true) { system(SystemControls.openSound(ctx)) },
            Row.Toggle(s(R.string.ui_sounds), Prefs.sounds),
        )
    }

    private fun apps() = Screen(s(R.string.apps), R.drawable.ic_squares_four_fill) {
        Os.apps.all().filter { !it.builtin }.map { a -> Row.Link(a.label) { app(a.label, a.packageName!!) } }
    }

    private fun app(label: String, pkg: String) = Screen(label, R.drawable.ic_squares_four_fill) {
        val hidden = pkg in Os.apps.hiddenIds()
        val version = runCatching { ctx.packageManager.getPackageInfo(pkg, 0).versionName }.getOrNull().orEmpty()
        listOf(
            Row.Act(s(R.string.version), version) {},
            Row.Pick(s(R.string.hide_home), hidden) { Os.apps.setHidden(pkg, !hidden) },
            Row.Act(s(R.string.app_info), chevron = true) { Os.apps.openInfo(ctx, pkg) },
            Row.Act(s(R.string.uninstall), destructive = true) { Os.apps.uninstall(ctx, pkg) },
        )
    }

    // Cinema -------------------------------------------------------------------------------------

    fun cinema(): Screen = Screen(s(R.string.cinema), R.drawable.ic_film_slate_fill, s(R.string.cinema_note)) {
        buildList {
            add(if (Nuvio.linked) Row.Link(s(R.string.nuvio_account), store[Prefs.nuvioName].ifEmpty { s(R.string.connected) }, s(R.string.nuvio_note)) { nuvio() }
            else Row.Act(s(R.string.nuvio_account), s(R.string.not_connected), s(R.string.nuvio_note), chevron = true) { stage.push(LinkPage(stage, LinkPage.Mode.NUVIO)) })
            add(Row.Act(s(R.string.stremio_account), if (Cinema.linked) s(R.string.connected) else s(R.string.not_connected), s(R.string.stremio_note), chevron = !Cinema.linked) {
                if (Cinema.linked) stage.dialog(s(R.string.stremio_account), s(R.string.stremio_unlink), s(R.string.disconnect) to {
                    Cinema.unlink()
                    stage.pop()
                }, s(R.string.cancel) to {})
                else stage.push(LinkPage(stage, LinkPage.Mode.STREMIO))
            })
            add(server(Accounts.plex, LinkPage.Mode.PLEX, R.string.plex_note))
            add(server(Accounts.jellyfin, LinkPage.Mode.JELLYFIN, R.string.server_note))
            add(server(Accounts.emby, LinkPage.Mode.EMBY, R.string.server_note))
            add(Row.Header(s(R.string.playback)))
            add(Row.Toggle(s(R.string.resume), Prefs.resume, s(R.string.resume_note)))
            add(Row.Link(s(R.string.captions), s(CAPTIONS.first { it.first == store[Prefs.captions] || it.first == "own" }.second)) { captions() })
            add(Row.Header(s(R.string.addons)))
            Cinema.addons().forEach { a -> add(Row.Link(a.name, s(if (a.on) R.string.on else R.string.off), a.description) { addon(a) }) }
            add(Row.Act(s(R.string.add_addon), chevron = true, note = s(R.string.add_addon_note)) { stage.push(LinkPage(stage, LinkPage.Mode.ADDON)) })
            add(Row.Header(s(R.string.plugins)))
            Plugins.all().forEach { r -> add(Row.Link(r.name, "${r.scripts.count { it.on }}/${r.scripts.size}", s(R.string.plugins_note)) { repo(r) }) }
            add(Row.Act(s(R.string.add_plugins), chevron = true, note = s(R.string.plugins_note)) { stage.push(LinkPage(stage, LinkPage.Mode.PLUGIN)) })
        }
    }

    private fun server(a: MediaServer, mode: LinkPage.Mode, note: Int) = if (!a.linked) Row.Act(a.name, s(R.string.not_connected), s(note), chevron = true) { stage.push(LinkPage(stage, mode)) }
    else Row.Act(a.name, a.who.ifEmpty { s(R.string.connected) }, s(note)) {
        stage.dialog(a.name, s(R.string.server_unlink, a.name), s(R.string.disconnect) to {
            a.unlink()
            stage.renew(true)
        }, s(R.string.cancel) to {})
    }

    /** Subtitles as on Apple TV: a ready style, or every part of it chosen by hand. */
    private fun captions(): Screen = Screen(s(R.string.captions), note = s(R.string.captions_note), show = Show.CAPTIONS) {
        val own = { store[Prefs.captions] = "own" }
        CAPTIONS.map { (id, name) -> Row.Pick(s(name), store[Prefs.captions] == id) { store[Prefs.captions] = id } } + if (store[Prefs.captions] != "own") emptyList() else listOf(
            Row.Header(s(R.string.caption_own)),
            choice(R.string.caption_font, Prefs.captionFont, options = Captions.FONTS.map { (id, n) -> id to s(n) }, show = Show.CAPTIONS, then = own),
            Row.Slide(s(R.string.caption_size), Prefs.captionSize, 50..200, 10, then = own),
            choice(R.string.color, Prefs.captionColor, options = Captions.COLORS.map { (id, _) -> id to s(Captions.NAMES.getValue(id)) }, show = Show.CAPTIONS, then = own),
            choice(R.string.caption_back, Prefs.captionBack, options = Captions.BACKS.map { (id, _) -> id to s(Captions.NAMES.getValue(id)) }, show = Show.CAPTIONS, then = own),
            Row.Slide(s(R.string.caption_opacity), Prefs.captionOpacity, 0..100, 10, then = own),
        )
    }

    private fun nuvio(): Screen = Screen(s(R.string.nuvio_account), R.drawable.ic_film_slate_fill, s(R.string.nuvio_sync_note)) {
        listOf(
            Row.Act(s(R.string.nuvio_sync), s(R.string.nuvio_counts, Cinema.addons().count { it.from == "nuvio" }, Plugins.all().filter { it.from == "nuvio" }.sumOf { it.scripts.size })) { PeoplePage.bring(stage) },
            Row.Act(s(R.string.profile), store[Prefs.nuvioName], chevron = true) {
                Os.async({ Nuvio.people() }) { r ->
                    r.onSuccess { stage.push(PeoplePage(stage, it)) }
                    r.onFailure { stage.toast(s(if (it is Nuvio.SignedOut) R.string.nuvio_expired else R.string.cinema_offline)) }
                }
            },
            Row.Act(s(R.string.disconnect), destructive = true) {
                stage.dialog(s(R.string.nuvio_account), s(R.string.nuvio_unlink), s(R.string.disconnect) to {
                    Nuvio.unlink()
                    stage.pop()
                }, s(R.string.cancel) to {})
            },
        )
    }

    private fun addon(a: Addon): Screen = Screen(a.name, R.drawable.ic_puzzle_piece_fill, a.description) {
        val on = Cinema.addons().any { it.url == a.url && it.on }
        listOf(
            Row.Pick(s(R.string.use), on) { Cinema.turn(a, !on) },
            Row.Act(s(R.string.version), a.version) {},
            Row.Act(s(R.string.remove), destructive = true) {
                Cinema.remove(a)
                stage.pop()
            },
        )
    }

    private fun repo(r: Repo): Screen = Screen(r.name, R.drawable.ic_puzzle_piece_fill, s(R.string.plugins_note)) {
        buildList {
            r.scripts.forEach { p -> if (p.usable) add(Row.Pick(p.name, p.on, listOf(p.description, p.languages.joinToString(" "), p.version).filter { it.isNotEmpty() }.joinToString("\n")) { Plugins.turn(p, !p.on) }) }
            add(Row.Act(s(R.string.remove), destructive = true) {
                Plugins.remove(r)
                stage.pop()
            })
        }
    }

    companion object {
        private val CAPTIONS = listOf(
            "outline" to R.string.caption_outline, "classic" to R.string.caption_classic, "large" to R.string.caption_large, "clear" to R.string.caption_clear, "own" to R.string.caption_own,
        )

        /** Tags written by tools/i18n.py, one per translated language. The empty tag follows the TV. */
        fun languages(ctx: Context): List<String> =
            listOf("") + ctx.assets.open("languages.txt").bufferedReader().readLines().filter { it.isNotBlank() }.sortedBy { nativeName(it).lowercase() }

        fun nativeName(tag: String): String {
            val l = Locale.forLanguageTag(tag)
            return l.getDisplayName(l).replaceFirstChar { it.titlecase(l) }
        }
    }
}

fun Context.activity(): android.app.Activity? {
    var c: Context? = this
    while (c is android.content.ContextWrapper) {
        if (c is android.app.Activity) return c
        c = c.baseContext
    }
    return null
}
