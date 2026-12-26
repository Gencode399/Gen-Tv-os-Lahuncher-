#!/usr/bin/env python3
"""Writes res/values*/strings.xml and assets/languages.txt.

English and Turkish come from strings.tsv. Every other language takes the terms Android itself has
already translated (Apache 2.0) and falls back to English for the rest. Community files named
strings.<tag>.tsv (key<TAB>text) win over both.

  tools/i18n.py <LineageOS TvSettings clone> <LineageOS frameworks/base clone>
"""
import pathlib, re, subprocess, sys
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parent.parent
RES = ROOT / "app/src/main/res"
TVS, SYS, CORE = "Settings/res", "packages/SystemUI/res", "core/res/res"

# Our key: where Android keeps the same term. The first hit in a language wins.
MAP = {
    "about": [(TVS, "about_preference")],
    "accessibility": [(TVS, "accessibility_category_title"), (CORE, "accessibility_binding_label")],
    "app_info": [(CORE, "app_info"), (SYS, "app_info")],
    "apps": [(TVS, "applications_category_title")],
    "audio": [(TVS, "sound_category_title"), (TVS, "device_sound")],
    "automatic": [(TVS, "resolution_selection_auto_title"), (TVS, "hdr_format_selection_auto_title")],
    "bold_text": [(TVS, "accessibility_toggle_bold_text_preference_title")],
    "button_back": [(SYS, "accessibility_back"), (CORE, "accessibility_system_action_back_label")],
    "button_home": [(SYS, "accessibility_home"), (CORE, "accessibility_system_action_home_label")],
    "cancel": [(CORE, "cancel"), (TVS, "settings_cancel")],
    "clock_24": [(TVS, "system_set_time_format")],
    "connected": [(TVS, "connected")],
    "contrast": [(TVS, "accessibility_toggle_high_text_contrast_preference_title")],
    "delete": [(CORE, "delete")],
    "device_name": [(TVS, "device_name")],
    "disconnect": [(TVS, "bluetooth_disconnect_action_title"), (CORE, "media_route_controller_disconnect")],
    "display": [(TVS, "display_category_title"), (TVS, "device_display")],
    "dnd": [(SYS, "quick_settings_dnd_label"), (CORE, "zen_mode_feature_name")],
    "done": [(CORE, "date_time_done"), (SYS, "quick_settings_done")],
    "enable": [(TVS, "device_apps_app_management_enable"), (SYS, "volume_odi_captions_hint_enable")],
    "enter_pin": [(CORE, "kg_pin_instructions"), (TVS, "pin_enter_pin")],
    "ethernet": [(TVS, "connectivity_ethernet")],
    "general": [(TVS, "system_general")],
    "hide": [(SYS, "controls_media_dismiss_button")],
    "home_screen": [(TVS, "system_home")],
    "key_enter": [(CORE, "keyboardview_keycode_enter")],
    "key_go": [(CORE, "ime_action_go")],
    "key_next": [(CORE, "ime_action_next")],
    "key_send": [(CORE, "ime_action_send")],
    "language": [(TVS, "system_language")],
    "later": [(SYS, "dream_setup_button_not_now"), (CORE, "autofill_save_notnow")],
    "loading": [(CORE, "loading")],
    "model": [(TVS, "about_model")],
    "move": [(SYS, "more_options_move")],
    "name": [(TVS, "input_header_names")],
    "network": [(TVS, "connectivity_network_category_title"), (TVS, "launcher_network_app_name")],
    "never": [(TVS, "match_content_frame_rate_never"), (CORE, "autofill_save_never")],
    "new_pin": [(CORE, "restr_pin_enter_new_pin")],
    "next": [(CORE, "autofill_continue_yes"), (CORE, "next_button_label")],
    "not_connected": [(TVS, "not_connected")],
    "off": [(TVS, "off")],
    "on": [(TVS, "on")],
    "open": [(TVS, "device_apps_app_management_open"), (CORE, "whichViewApplicationLabel")],
    "power_off": [(CORE, "global_action_power_off"), (CORE, "power_off")],
    "q_medium": [(SYS, "accessibility_magnification_medium")],
    "remotes": [(TVS, "remotes_and_accessories_category_title"), (TVS, "connected_devices_slice_pref_title")],
    "remove": [(SYS, "controls_dialog_remove"), (CORE, "kg_reordering_delete_drop_target_text")],
    "repeat_pin": [(TVS, "pin_enter_again"), (CORE, "restr_pin_confirm_pin")],
    "reset": [(CORE, "reset"), (SYS, "reset")],
    "resolution": [(TVS, "resolution_selection_title")],
    "resume_short": [(CORE, "autofill_continue_yes")],
    "screen_saver": [(TVS, "device_daydream"), (SYS, "start_dreams")],
    "search": [(CORE, "search_go")],
    "settings": [(TVS, "launcher_settings_app_name"), (CORE, "global_action_settings")],
    "shift": [(CORE, "keyboardview_keycode_shift")],
    "sound_settings": [(SYS, "accessibility_volume_settings")],
    "space": [(SYS, "keyboard_key_space")],
    "start_now": [(TVS, "device_daydreams_test")],
    "subtitles": [(TVS, "accessibility_captions")],
    "system": [(CORE, "notification_app_name_system"), (SYS, "keyboard_shortcut_group_system")],
    "system_accessibility": [(TVS, "accessibility_category_title")],
    "ui_sounds": [(TVS, "device_sound_effects")],
    "uninstall": [(TVS, "device_apps_app_management_uninstall")],
    "unknown": [(CORE, "unknownName")],
    "update": [(TVS, "about_system_update")],
    "update_install": [(CORE, "autofill_update_yes")],
    "volume": [(CORE, "volume_unknown")],
    "wallpaper": [(CORE, "wallpaper_binding_label")],
}
OLD = {"iw": "he", "in": "id", "ji": "yi"}


def git(repo, *args):
    return subprocess.run(["git", "-C", repo, *args], capture_output=True, text=True, check=True).stdout


def folders(repo, base):
    names = git(repo, "ls-tree", "-r", "--name-only", "HEAD", base + "/")
    return set(re.findall(rf"^{re.escape(base)}/values-([^/]+)/strings\.xml$", names, re.M))


def tag(q):
    if q.startswith("b+"):
        return q[2:].replace("+", "-")
    lang, _, region = q.partition("-r")
    return OLD.get(lang, lang) + ("-" + region if region else "")


def read(repo, base, q):
    try:
        root = ET.fromstring(git(repo, "show", f"HEAD:{base}/values-{q}/strings.xml"))
    except (subprocess.CalledProcessError, ET.ParseError):
        return {}
    out = {}
    for s in root.iter("string"):
        t = " ".join("".join(s.itertext()).split())
        if len(t) > 1 and t[0] == t[-1] == '"':
            t = t[1:-1]
        t = re.sub(r"\\u([0-9a-fA-F]{4})", lambda m: chr(int(m[1], 16)), t)
        t = re.sub(r"\\([\"'@?])", r"\1", t)
        t = t.replace("...", "…")
        if t and "%" not in t:
            out[s.get("name")] = t
    return out


def xml(strings):
    lines = ['<?xml version="1.0" encoding="utf-8"?>', "<!-- Generated by tools/i18n.py. -->", "<resources>"]
    for k, v in strings.items():
        v = v.replace("&", "&amp;").replace("<", "&lt;").replace("'", "\\'").replace('"', '\\"')
        v = "\\" + v if v[0] in "@?" else v
        lines.append(f'    <string name="{k}">{v}</string>')
    return "\n".join(lines + ["</resources>", ""])


def write(folder, strings):
    (RES / folder).mkdir(parents=True, exist_ok=True)
    (RES / folder / "strings.xml").write_text(xml(strings))


def main(tvs, fb):
    en, tr = {}, {}
    for line in (ROOT / "tools/strings.tsv").read_text().splitlines():
        k, en[k], tr[k] = line.split("\t")
    # Include flavor manifests: for example, service_label is referenced only by the TV APK.
    used = {m for p in (ROOT / "app/src").rglob("*") if p.suffix in (".kt", ".java", ".xml") and "values" not in p.parent.name
            for m in re.findall(r"(?:R\.string\.|@string/)(\w+)", p.read_text())} - {"app_name"}
    if used - en.keys() or en.keys() - used:
        sys.exit(f"missing {sorted(used - en.keys())}, unused {sorted(en.keys() - used)}")
    write("values", {"app_name": "Gen TV OS", **en})
    write("values-tr", tr)
    tags = ["en", "tr"]
    repo = {TVS: tvs, SYS: fb, CORE: fb}
    for q in sorted(folders(tvs, TVS) & folders(fb, CORE)):
        if q == "tr" or q.startswith("en-") or q[0].isdigit():
            continue
        have = {b: read(repo[b], b, q) for b in (TVS, SYS, CORE)}
        out = {}
        for k in en:
            hit = next((have[b][n] for b, n in MAP.get(k, []) if n in have[b]), None)
            if hit:
                out[k] = hit
        extra = ROOT / f"tools/strings.{tag(q)}.tsv"
        if not extra.exists() and "-r" in q:
            extra = ROOT / f"tools/strings.{q.partition('-')[0]}.tsv"  # es-US reads the es file
        if extra.exists():
            own = dict(l.split("\t") for l in extra.read_text().splitlines())
            if own.keys() - en.keys():
                sys.exit(f"{extra.name}: unknown keys {sorted(own.keys() - en.keys())}")
            for k, v in own.items():
                if re.findall(r"%\d\$\w", v) and sorted(re.findall(r"%\d\$\w", v)) != sorted(re.findall(r"%\d\$\w", en[k])):
                    sys.exit(f"{extra.name}: placeholders of {k} differ")
            out.update(own)
        if len(out) < len(MAP) * 0.8:
            print(f"skipped {q}: only {len(out)} terms")
            continue
        write("values-" + q, out)
        tags.append(tag(q))
        print(tag(q), len(out), "of", len(en))
    (ROOT / "app/src/main/assets/languages.txt").write_text("\n".join(tags) + "\n")
    print(len(tags), "languages")


main(*sys.argv[1:])
