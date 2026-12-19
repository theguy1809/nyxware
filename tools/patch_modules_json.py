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

NEW_SETTINGS = [
    {"t": "toggle", "name": "Auto ladder", "value": True},
    {"t": "toggle", "name": "Silent aim", "value": False},
    {"t": "toggle", "name": "Allow staircase up", "value": True},
    {"t": "toggle", "name": "Limit blocks", "value": False},
    {"t": "slider", "name": "Fail delay", "prefix": "", "suffix": "ms",
     "value": 100.0, "min": 0.0, "max": 500.0, "step": 50.0,
     "options": None, "labels": None},
    {"t": "slider", "name": "Return delay", "prefix": "", "suffix": "t",
     "value": 3.0, "min": 0.0, "max": 6.0, "step": 1.0,
     "options": None, "labels": None},
    {"t": "slider", "name": "Reset angle delay", "prefix": "", "suffix": "t",
     "value": 3.0, "min": 0.0, "max": 6.0, "step": 1.0,
     "options": None, "labels": None},
    {"t": "slider", "name": "Speed", "prefix": "", "suffix": "",
     "value": 3.5, "min": 1.0, "max": 10.0, "step": 0.1,
     "options": None, "labels": None},
    {"t": "toggle", "name": "Blacklist", "value": True},
    {"t": "toggle", "name": "Held whitelist", "value": False},
]


def slider(name, suffix, value, low, high, step, description=None):
    return {"t": "slider", "name": name, "prefix": "", "suffix": suffix,
            "value": value, "min": low, "max": high, "step": step,
            "options": None, "labels": None}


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

FAKE_LAG_SETTINGS = [
    {"t": "desc", "name": "Simulates lag by delaying outgoing packets."},
    slider("Delay", "ms", 100.0, 1.0, 1000.0, 10.0),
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

OVERRIDES = {
    "Backtrack": BACKTRACK_SETTINGS,
    "Blink": BLINK_SETTINGS,
    "Fake Lag": FAKE_LAG_SETTINGS,
}


def override_settings(modules, name, settings):
    for module in modules:
        if module.get("name") == name:
            module["settings"] = [dict(s) for s in settings]
            return True
    return False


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
        module = None
        for entry in modules:
            if entry.get("name") == "Clutch":
                module = entry
                break
        if module is None:
            print("error: Clutch module not found")
            return 4
        settings = module.setdefault("settings", [])
        existing = set(s.get("name") for s in settings if s.get("name"))
        added = 0
        for setting in NEW_SETTINGS:
            if setting["name"] in existing:
                continue
            settings.append(dict(setting))
            added += 1
        for entry in modules:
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
        added_module = ensure_module(modules, KNOCKBACK_DELAY)
        overridden = []
        for name, settings in OVERRIDES.items():
            if override_settings(modules, name, settings):
                overridden.append(name)
        data = json.dumps(modules, ensure_ascii=False, indent=1).encode("utf-8")

        with zipfile.ZipFile(temp, "w", zipfile.ZIP_DEFLATED) as out:
            for info in src.infolist():
                out.writestr(info, data if info.filename == ENTRY else src.read(info))

    os.replace(temp, target)
    print("modules.json: %d settings added to Clutch, Knockback Delay %s, settings set for %s -> %s"
          % (added, "added" if added_module else "present", ", ".join(overridden), target))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
