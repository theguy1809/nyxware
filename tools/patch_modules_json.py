#!/usr/bin/env python3
"""Patch assets/clickgui/modules.json inside the client jar.

* Adds the missing clutch settings to the Clutch entry.
* Adds the Knockback Delay module entry when missing.
* Sets the settings of Backtrack, Blink and Fake Lag to the ported ones.

usage: patch_modules_json.py <jar> [jar-out]

Existing settings keep their names and values, so saved configs stay valid.
Missing settings are appended in their canonical order.
"""
import json
import os
import sys
import zipfile

ENTRY = "assets/clickgui/modules.json"

def slider(name, suffix, value, low, high, step, description=None):
    return {"t": "slider", "name": name, "prefix": "", "suffix": suffix,
            "value": value, "min": low, "max": high, "step": step,
            "options": None, "labels": None}


# reference source Clutch settings (gg.reference.module.blatant.Clutch constructor).
# The two LimitValue block lists (Blacklist blocks / Held block whitelist) have
# no list setting in Nyxware, so they use the built-in default block lists.
CLUTCH_SETTINGS = [
    {"t": "desc", "name": "Saves yourself from falling"},
    {"t": "toggle", "name": "On void", "value": True},
    {"t": "toggle", "name": "On lethal fall", "value": True},
    {"t": "toggle", "name": "On more than x blocks", "value": False},
    slider("Blocks", "#", 6.0, 3.0, 10.0, 1.0),
    {"t": "toggle", "name": "Auto ladder", "value": True},
    slider("Speed", "", 3.5, 1.0, 10.0, 0.1),
    {"t": "toggle", "name": "Silent aim", "value": False},
    {"t": "toggle", "name": "Reset angle", "value": True},
    slider("Reset angle delay", " tick", 3.0, 0.0, 6.0, 1.0),
    {"t": "toggle", "name": "Return to last slot", "value": True},
    slider("Return delay", " tick", 3.0, 0.0, 6.0, 1.0),
    slider("Clutch move delay", " tick", 3.0, 0.0, 6.0, 1.0),
    slider("Fail delay", " ms", 100.0, 0.0, 500.0, 50.0),
    {"t": "toggle", "name": "Allow staircase up", "value": True},
    {"t": "toggle", "name": "Show block count", "value": False},
    {"t": "toggle", "name": "Limit blocks", "value": False},
    slider("Max blocks", "#", 5.0, 1.0, 10.0, 1.0),
    {"t": "toggle", "name": "Blacklist", "value": True},
    {"t": "toggle", "name": "Held whitelist", "value": False},
]


KNOCKBACK_DELAY = {
    "cls": "N571",
    "name": "Knockback Delay",
    "category": "combat",
    "enabled": False,
    "noToggle": False,
    "hidden": False,
    "key": 0,
    "lite": False,
    "failed": None,
    "settings": [
        {"t": "desc", "name": "Delays incoming knockback packets."},
        slider("Chance", "%", 40.0, 0.0, 100.0, 1.0),
        slider("Air delay", "ms", 50.0, 0.0, 500.0, 10.0),
        slider("Ground delay", "ms", 200.0, 0.0, 500.0, 10.0),
        {"t": "toggle", "name": "Water check", "value": False},
    ],
}


FULLBRIGHT = {
    "cls": "F256",
    "name": "Fullbright",
    "category": "render",
    "enabled": False,
    "noToggle": False,
    "hidden": False,
    "key": 0,
    "lite": False,
    "failed": None,
    "settings": [
        {"t": "mode", "name": "Mode", "prefix": "", "suffix": "", "value": 0.0,
         "min": 0.0, "max": 1.0, "step": 1.0,
         "options": ["Night Vision", "Gamma"], "labels": None},
        {"t": "toggle", "name": "Fade", "value": False},
    ],
}


ANTIVOID = {
    "cls": "R404",
    "name": "AntiVoid",
    "category": "player",
    "enabled": False,
    "noToggle": False,
    "hidden": False,
    "key": 0,
    "lite": False,
    "failed": None,
    "settings": [
        {"t": "desc", "name": "Prevents falling into the void."},
        {"t": "mode", "name": "Mode", "prefix": "", "suffix": "", "value": 0.0,
         "min": 0.0, "max": 2.0, "step": 1.0,
         "options": ["Vanilla", "NCP", "Blink"], "labels": None},
        slider("Distance", " blocks", 5.0, 0.5, 10.0, 0.5),
        {"t": "toggle", "name": "Stop in water", "value": True},
        {"t": "toggle", "name": "Safe check", "value": True},
    ],
}

BACKTRACK_SETTINGS = [
    {"t": "desc", "name": "Delays the target's server position to hit past positions."},
    slider("Latency", "ms", 50.0, 0.0, 500.0, 5.0),
    {"t": "toggle", "name": "Render server pos", "value": True},
]

BLINK_SETTINGS = [
    {"t": "desc", "name": "Chokes packets until disabled."},
    {"t": "toggle", "name": "Bidirectional", "value": False},
    {"t": "toggle", "name": "Breadcrumbs", "value": False},
    {"t": "toggle", "name": "Spawn fake", "value": False},
    {"t": "toggle", "name": "Auto send", "value": False},
    slider("Send threshold", "", 50.0, 0.0, 100.0, 1.0),
    {"t": "toggle", "name": "Show blink ticks", "value": False},
    {"t": "toggle", "name": "Cancel knockback", "value": False},
]

DISPLACE_SETTINGS = [
    {"t": "desc", "name": "Allows dealing knockback at a different angle."},
    {"t": "desc", "name": "Main"},
    {"t": "mode", "name": "Mode", "prefix": "", "suffix": "", "value": 0.0,
     "min": 0.0, "max": 4.0, "step": 1.0,
     "options": ["Left", "Right", "Random", "Strafe", "Strafe inverted"], "labels": None},
    {"t": "toggle", "name": "Use last strafe", "value": False},
    slider("Angle", "\u00b0", 90.0, 45.0, 180.0, 1.0),
    slider("Cooldown", "t", 5.0, 0.0, 40.0, 1.0),
    {"t": "toggle", "name": "Hide rotation from players", "value": False},
    {"t": "desc", "name": "Condition"},
    {"t": "toggle", "name": "Not taking knockback", "value": False},
    {"t": "toggle", "name": "Holding weapon", "value": False},
    {"t": "toggle", "name": "Knockback enchantment", "value": False},
    {"t": "toggle", "name": "Target facing away", "value": False},
    {"t": "desc", "name": "Activate with"},
    {"t": "toggle", "name": "Manual", "value": True},
    {"t": "toggle", "name": "AutoClicker", "value": True},
    {"t": "toggle", "name": "KillAura", "value": True},
    {"t": "toggle", "name": "Override attacks", "value": True},
]

FAKE_LAG_SETTINGS = [
    {"t": "desc", "name": "Simulates lag by delaying outgoing packets."},
    {"t": "mode", "name": "Mode", "prefix": "", "suffix": "", "value": 0.0,
     "min": 0.0, "max": 2.0, "step": 1.0,
     "options": ["Latency", "Dynamic", "Repel"], "labels": None},
    slider("Delay", "ms", 100.0, 1.0, 1000.0, 10.0),
    slider("Transmission offset", "", 5.0, 0.0, 50.0, 1.0),
    {"t": "toggle", "name": "Disable on attack", "value": False},
    {"t": "toggle", "name": "Show server position", "value": False},
]

SCAFFOLD_ADDITIONS = [
    {"t": "mode", "name": "Mode", "prefix": "", "suffix": "", "value": 0.0,
     "min": 0.0, "max": 1.0, "step": 1.0,
     "options": ["Classic", "Rise Telly"], "labels": None},
    slider("Rotation Speed", "", 10.0, 0.0, 10.0, 0.1),
    slider("Watchdog Telly Rotation Speed", "", 68.0, 1.0, 180.0, 1.0),
    slider("Rotation Block Rotation Speed", "", 180.0, 1.0, 180.0, 1.0),
    slider("Watchdog Telly Jump Delay", " ticks", 0.0, 0.0, 10.0, 1.0),
    {"t": "mode", "name": "Ray Cast", "prefix": "", "suffix": "", "value": 2.0,
     "min": 0.0, "max": 2.0, "step": 1.0,
     "options": ["Strict", "Normal", "Off"], "labels": None},
    {"t": "toggle", "name": "Same Y", "value": True},
    {"t": "toggle", "name": "Movement Correction", "value": True},
    {"t": "toggle", "name": "Safe Walk", "value": False},
    {"t": "toggle", "name": "Downwards (Press Sneak)", "value": True},
    {"t": "toggle", "name": "Rotation Block Boost", "value": True},
    {"t": "toggle", "name": "Boost Only While Holding Jump", "value": False},
    {"t": "toggle", "name": "Telly Only on Right Click", "value": False},
    {"t": "toggle", "name": "Disable On Flag", "value": True},
    {"t": "toggle", "name": "Render", "value": True},
    {"t": "toggle", "name": "Keep Y with speed", "value": False},
    {"t": "toggle", "name": "Spoof item", "value": False},
]

SCAFFOLD_ROTATIONS = ["None", "Strict", "Smooth", "Simple", "Lazy", "Offset", "Perfect Brute"]

SPRINT_ADDITIONS = [
    {"t": "toggle", "name": "Cancel Invis", "value": False},
]

def heading(name):
    return {"t": "desc", "name": name}


AUTO_BLOCK_SETTINGS = [
    heading("Main"),
    slider("Range", " blocks", 3.1, 2.0, 6.0, 0.1),
    slider("Maximum hurt time", " ms", 300.0, 50.0, 500.0, 5.0),
    slider("Maximum hold duration", " ms", 250.0, 50.0, 500.0, 5.0),
    heading("Force block animation"),
    {"t": "toggle", "name": "Enabled", "value": False},
    {"t": "toggle", "name": "Only within range", "value": False},
    heading("Lag"),
    slider("Chance", " %", 0.0, 0.0, 100.0, 1.0),
    slider("Maximum duration", " ms", 100.0, 50.0, 500.0, 5.0),
    {"t": "toggle", "name": "Prevent delaying attacks", "value": True},
    {"t": "toggle", "name": "Block again immediately", "value": False},
    heading("Conditions"),
    {"t": "toggle", "name": "Left mouse pressed", "value": False},
    {"t": "toggle", "name": "Right mouse pressed", "value": False},
    {"t": "toggle", "name": "Damaged", "value": False},
]


OVERRIDES = {
    "AutoBlock": AUTO_BLOCK_SETTINGS,
    "Clutch": CLUTCH_SETTINGS,
    "Backtrack": BACKTRACK_SETTINGS,
    "Blink": BLINK_SETTINGS,
    "Fake Lag": FAKE_LAG_SETTINGS,
}


KILLAURA_REMOVED = {"Debug logging"}


def strip_killaura_removed(modules):
    for module in modules:
        if module.get("name") == "KillAura":
            settings = module.get("settings", [])
            module["settings"] = [s for s in settings if s.get("name") not in KILLAURA_REMOVED]
            return True
    return False


def remove_module(modules, name):
    for index, module in enumerate(modules):
        if module.get("name") == name:
            del modules[index]
            return True
    return False


def override_settings(modules, name, settings):
    for module in modules:
        if module.get("name") == name:
            module["settings"] = [dict(s) for s in settings]
            return True
    return False


LEGIT_SETTING = {"t": "toggle", "name": "Legit", "value": False}

# Only modules with source here implement the Legit toggle.  Every other
# module would show a setting that changes nothing, so remove it there.
LEGIT_MODULES = {
    "AutoBlock", "Backtrack", "Blink", "Clutch",
    "Fake Lag", "KillAura", "Knockback Delay", "Scaffold",
}


def patch_legit(modules):
    """Keeps Legit only on the modules that implement it."""
    added = 0
    removed = 0
    for module in modules:
        name = module.get("name")
        settings = module.setdefault("settings", [])
        has = any(s.get("name") == "Legit" and s.get("t") == "toggle" for s in settings)
        if name in LEGIT_MODULES:
            if not has:
                settings.append(dict(LEGIT_SETTING))
                added += 1
        elif has:
            module["settings"] = [s for s in settings
                                  if not (s.get("name") == "Legit" and s.get("t") == "toggle")]
            removed += 1
    return added, removed


def ensure_module(modules, entry):
    for module in modules:
        if module.get("name") == entry["name"]:
            return False
    modules.append(entry)
    return True


def main(argv):
    if len(argv) < 2:
        print("usage: patch_modules_json.py <jar> [jar-out]")
        return 2
    source = argv[1]
    target = argv[2] if len(argv) > 2 else source
    temp = target + ".tmp"

    with zipfile.ZipFile(source) as src:
        try:
            raw = src.read(ENTRY)
        except KeyError:
            print("error: %s not found in %s" % (ENTRY, source))
            return 3
        modules = json.loads(raw.decode("utf-8"))
        for entry in modules:
            if entry.get("name") == "Sprint":
                settings = entry.setdefault("settings", [])
                existing = set(s.get("name") for s in settings if s.get("name"))
                for setting in SPRINT_ADDITIONS:
                    if setting["name"] in existing:
                        continue
                    settings.append(dict(setting))
            if entry.get("name") == "Scaffold":
                settings = entry.setdefault("settings", [])
                existing = set(s.get("name") for s in settings if s.get("name"))
                for setting in SCAFFOLD_ADDITIONS:
                    if setting["name"] in existing:
                        continue
                    settings.append(dict(setting))
                for setting in settings:
                    if setting.get("name") == "Rotation" and setting.get("t") == "mode":
                        setting["options"] = list(SCAFFOLD_ROTATIONS)
                        setting["max"] = float(len(SCAFFOLD_ROTATIONS) - 1)
                        setting["value"] = min(float(setting.get("value", 0.0)), float(len(SCAFFOLD_ROTATIONS) - 1))
                        setting["labels"] = {"0.0": "\u00a7cNone"}
                break
        strip_killaura_removed(modules)
        added_module = ensure_module(modules, KNOCKBACK_DELAY)
        added_fullbright = ensure_module(modules, FULLBRIGHT)
        added_antivoid = ensure_module(modules, ANTIVOID)
        overridden = []
        for name, settings in OVERRIDES.items():
            if override_settings(modules, name, settings):
                overridden.append(name)
        legit_added, legit_removed = patch_legit(modules)
        data = json.dumps(modules, ensure_ascii=False, indent=1).encode("utf-8")

        with zipfile.ZipFile(temp, "w", zipfile.ZIP_DEFLATED) as out:
            for info in src.infolist():
                out.writestr(info, data if info.filename == ENTRY else src.read(info))

    os.replace(temp, target)
    print("modules.json: Knockback Delay %s, Fullbright %s, AntiVoid %s, settings set for %s, Legit added to %d, removed from %d -> %s"
          % ("added" if added_module else "present", "added" if added_fullbright else "present",
             "added" if added_antivoid else "present",
             ", ".join(overridden), legit_added, legit_removed, target))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
