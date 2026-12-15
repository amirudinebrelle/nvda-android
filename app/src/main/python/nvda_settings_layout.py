"""NVDA's settings dialog, in NVDA's order, with NVDA's own strings.

This module is the single description of what the settings window must look like, so the Android
screen can be drawn from NVDA's structure instead of an invented one. Two rules come from the user
and are applied here rather than in the UI code:

* every label is NVDA's own, taken from the translation that ships with this port (nvda.po);
* every category NVDA has appears in NVDA's order, and a category this port has not built says so
  plainly instead of disappearing or apologising.

The category order and the control order inside each panel follow NVDA's own settings dialog as
documented in the user guide (NVDA 2026.3.2), not our convenience.
"""

import json
import traceback

import _diag

# id, the English label NVDA shows (the msgid), and whether this port has the panel.
# The order is NVDA's, from the user guide's settings chapter.
CATEGORIES = [
	("general", "General", False, "لم يُنقل بعد: إعدادات NVDA العامة (اللغة، حفظ الإعدادات عند الخروج، فحص التحديثات)."),
	("speech", "Speech", True, ""),
	("braille", "Braille", False, "لم يُنقل بعد: لا إخراج برايل ولا إدخال برايل في هذا المنفذ."),
	("audio", "Audio", False, "لم يُنقل بعد: لا خفض لأصوات التطبيقات ولا تقسيم للصوت ولا اختيار لجهاز الخروج."),
	("privacy", "Privacy and Security", True, ""),
	("vision", "Vision", False, "لم يُنقل بعد: لا تمييز بصري ولا ستارة شاشة."),
	("magnifier", "Magnifier", False, "لم يُنقل بعد: التكبير غير منقول إلى هذا المنفذ."),
	("keyboard", "Keyboard", True, ""),
	("mouse", "Mouse", False, "لا ينطبق: لا فأرة في أندرويد."),
	("touch", "Touch Interaction", False, "لم يُنقل بعد: أوضاع اللمس الأربعة في NVDA غير منقولة، واللمس هنا يعالجه أندرويد."),
	("review", "Review Cursor", False, "لم يُنقل بعد: مؤشر الاستعراض نفسه غير منقول."),
	("object", "Object Presentation", False, "لم يُنقل بعد: ما ينطقه NVDA عن الأدوار والحالات يُبنى هنا في Kotlin لا في إعدادات NVDA."),
	("input", "Input Composition", False, "لا ينطبق: خاص بكتابة الأحرف الآسيوية على ويندوز."),
	("browse", "Browse Mode", False, "لم يُنقل بعد: نمط التصفح والتنقل في الويب غير منقولين."),
	("formatting", "Document Formatting", False, "لم يُنقل بعد: الإعلان عن التنسيق يحتاج نموذج مستند غير موجود."),
	("navigation", "Document Navigation", False, "لم يُنقل بعد: يحتاج نموذج مستند غير موجود."),
	("math", "Math Settings", False, "لم يُنقل بعد: قراءة المحتوى الرياضي غير منقولة."),
	("addonStore", "Add-on Store", False, "لم يُنقل بعد: المتجر عندنا يقرأ القناة الثابتة فقط، بلا إعدادات قناة أو إشعارات تحديث."),
	("remote", "Remote Access", False, "لم يُنقل بعد: الوصول عن بعد غير منقول."),
	("ocr", "Windows OCR", False, "لا ينطبق: التعرّف الضوئي هنا خاص بويندوز."),
	("advanced", "Advanced", False, "لم يُنقل بعد: الإعدادات المتقدمة في NVDA تخصّ التصحيح والتجارب."),
]

# The Speech panel, in NVDA's control order. Each entry:
# id, kind, the English label NVDA shows, the NVDA config key it drives (or "" when the control is
# a dialog or a list), and whether this port implements it.
SPEECH_CONTROLS = [
	("synth", "button", "Change...", "", True),
	("voice", "combo", "Voice:", "", True),
	("variant", "combo", "Variant:", "variant", True),
	("rate", "slider", "Rate:", "rate", True),
	("rateBoost", "check", "Rate boost:", "rateBoost", True),
	("pitch", "slider", "Pitch:", "pitch", True),
	("volume", "slider", "Volume:", "volume", True),
	("inflection", "slider", "Inflection:", "inflection", True),
	("autoLanguage", "check", "Automatic language switching", "autoLanguageSwitching", True),
	("autoDialect", "check", "Automatic dialect switching", "autoDialectSwitching", True),
	("reportLanguage", "check", "Report language changes", "reportLanguage", True),
	("reportNotSupportedLanguage", "combo", "Report when switching to language is not supported by synthesizer", "reportNotSupportedLanguage", True),
	("symbolLevel", "combo", "Punctuation/symbol level:", "symbolLevel", True),
	("trustVoiceLanguage", "check", "Trust voice's language when processing characters and symbols", "trustVoiceLanguage", False),
	("unicodeNormalization", "combo", "Unicode normalization", "unicodeNormalization", False),
	("sayAllReadingUnit", "combo", "Say all reads by:", "sayAllReadingUnit", False),
	("reportNormalized", "check", "Report \"Normalized\" when navigating by character", "reportNormalizedForCharacterNavigation", False),
	("cldrData", "check", "Include Unicode Consortium data (including emoji) when processing characters and symbols", "symbolDictionaries", True),
	("capPitch", "slider", "Capital pitch change percentage", "capPitchChange", True),
	("sayCap", "check", "Say \"cap\" before capitals", "sayCapForCapitals", True),
	("beepCaps", "check", "Beep for capitals", "beepForCapitals", True),
	("spelling", "check", "Use spelling functionality if supported", "useSpellingFunctionality", True),
	("delayedCharacterDescriptions", "check", "Delayed descriptions for characters on cursor movement", "delayedCharacterDescriptions", True),
	("speechModes", "list", "Modes available in the Cycle speech mode command", "excludedSpeechModes", True),
]

# The Keyboard panel, in NVDA's control order.
KEYBOARD_CONTROLS = [
	("keyboardLayout", "combo", "Keyboard layout", "keyboardLayout", False),
	("echoChars", "combo", "Speak typed characters", "speakTypedCharacters", True),
	("echoWords", "combo", "Speak typed words", "speakTypedWords", True),
	("speakCommandKeys", "check", "Speak command keys", "speakCommandKeys", False),
	("interruptForChars", "check", "Speech interrupt for typed characters", "speechInterruptForCharacters", False),
	("interruptForEnter", "check", "Speech interrupt for Enter key", "speechInterruptForEnter", False),
	("allowSkimReading", "check", "Allow skim reading in Say All", "allowSkimReadingInSayAll", False),
	("beepLowercaseWithCapsLock", "check", "Beep if Typing Lowercase Letters when Caps Lock is On", "beepForLowercaseWithCapslock", False),
	("playSpellingErrors", "check", "Play sound for spelling errors while typing", "playSoundForSpellingErrors", False),
	("handleKeysFromOtherApps", "check", "Handle keys from other applications", "handleInjectedKeys", False),
	("multiPressTimeout", "slider", "Multiple key press timeout", "multiPressTimeout", False),
]

PRIVACY_CONTROLS = [
	("diagnosticLogLevel", "combo", "Logging level", "diagnosticLogLevel", True),
]

PANELS = {
	"speech": SPEECH_CONTROLS,
	"privacy": PRIVACY_CONTROLS,
	"keyboard": KEYBOARD_CONTROLS,
}


def _label(msgid):
	"""NVDA's own translation of one label, or the English text if the port has no translation."""
	try:
		translated = _(msgid)  # noqa: F821 - installed by languageHandler at boot
	except Exception:
		return msgid
	return translated or msgid


def categories():
	"""The category list NVDA shows, in NVDA's order, with a plain state for each."""
	out = []
	for identifier, msgid, ported, reason in CATEGORIES:
		out.append(
			{
				"id": identifier,
				"label": _label(msgid),
				"msgid": msgid,
				"ported": bool(ported),
				"reason": "" if ported else reason,
			},
		)
	return out


def panel(identifier):
	"""One panel's controls, in NVDA's order, with NVDA's labels and this port's state."""
	controls = PANELS.get(str(identifier))
	if controls is None:
		return []
	out = []
	for identifier_, kind, msgid, key, implemented in controls:
		out.append(
			{
				"id": identifier_,
				"kind": kind,
				"label": _label(msgid),
				"msgid": msgid,
				"key": key,
				"implemented": bool(implemented),
			},
		)
	return out


def describe():
	"""Everything the settings window needs to draw itself, as JSON."""
	try:
		return json.dumps(
			{
				"title": _label("NVDA settings"),
				"categories": categories(),
				"panels": {name: panel(name) for name in PANELS},
				"buttons": {
					"ok": _label("OK"),
					"cancel": _label("Cancel"),
					"apply": _label("Apply"),
				},
			},
			ensure_ascii=False,
		)
	except Exception:
		_diag.log("settings layout failed: " + traceback.format_exc())
		return json.dumps({"categories": [], "panels": {}, "error": traceback.format_exc()})


# --- Cancel has to mean something ---------------------------------------


_SNAPSHOT_KEYS = (
	"rate",
	"pitch",
	"volume",
	"inflection",
	"variant",
	"rateBoost",
	"spelling",
	"capPitch",
	"sayCap",
	"beepCaps",
	"autoLanguage",
	"autoDialect",
	"reportLanguage",
	"reportNotSupportedLanguage",
	"delayedCharacterDescriptions",
	"symbolLevel",
	"echoChars",
	"echoWords",
	"cldrData",
	"modernRegex",
	"diagnosticLogLevel",
	"synth",
	"voice",
)


def snapshot():
	"""Every value the settings window can change, as it is right now.

	NVDA's Cancel discards what you changed, so the window needs a point to return to. This is
	that point: taken when a panel opens, restored if the user cancels.
	"""
	import reader

	try:
		values = json.loads(reader.get_settings())
	except Exception:
		_diag.log("settings snapshot failed: " + traceback.format_exc())
		return json.dumps({"ok": False})
	kept = {key: values[key] for key in _SNAPSHOT_KEYS if key in values}
	kept["ok"] = True
	return json.dumps(kept, ensure_ascii=False)


def restore(payload):
	"""Put every value in the snapshot back, so Cancel really cancels."""
	import reader

	try:
		values = payload if isinstance(payload, dict) else json.loads(payload)
	except Exception:
		_diag.log("settings restore: unreadable snapshot")
		return "لقطة الإعدادات غير صالحة"
	failures = []
	for key, value in values.items():
		if key == "ok" or key not in _SNAPSHOT_KEYS:
			continue
		result = reader.set_setting(key, value)
		if result != "ok":
			failures.append(key + ": " + str(result))
	if failures:
		_diag.log("settings restore incomplete: " + "; ".join(failures))
		return "لم تُرجع كل الإعدادات: " + "; ".join(failures)
	return "ok"
