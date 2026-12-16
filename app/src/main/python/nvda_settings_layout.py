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
import _l10n

# id, the English label NVDA shows (the msgid), whether this port has the panel,
# and (en_reason, ar_reason) for unported categories.
CATEGORIES = [
	("general", "General", True, ("", "")),
	("speech", "Speech", True, ("", "")),
	("braille", "Braille", False, (
		"Not ported yet: no braille output or braille input yet.",
		"لم يُنقل بعد: لا إخراج برايل ولا إدخال برايل في هذا المنفذ.",
	)),
	("audio", "Audio", False, (
		"Not ported yet: audio ducking, audio split, and output device selection.",
		"لم يُنقل بعد: لا خفض لأصوات التطبيقات ولا تقسيم للصوت ولا اختيار لجهاز الخروج.",
	)),
	("privacy", "Privacy and Security", True, ("", "")),
	("vision", "Vision", True, ("", "")),
	("magnifier", "Magnifier", False, (
		"Not ported yet: screen magnification is not ported.",
		"لم يُنقل بعد: التكبير غير منقول إلى هذا المنفذ.",
	)),
	("keyboard", "Keyboard", True, ("", "")),
	("mouse", "Mouse", False, (
		"Not applicable: no mouse on Android.",
		"لا ينطبق: لا فأرة في أندرويد.",
	)),
	("touch", "Touch Interaction", True, ("", "")),
	("review", "Review Cursor", False, (
		"Not ported yet: review cursor settings.",
		"لم يُنقل بعد: مؤشر الاستعراض نفسه غير منقول.",
	)),
	("object", "Object Presentation", False, (
		"Not ported yet: object role and state announcements are built natively in Kotlin.",
		"لم يُنقل بعد: ما ينطقه NVDA عن الأدوار والحالات يُبنى هنا في Kotlin لا في إعدادات NVDA.",
	)),
	("input", "Input Composition", False, (
		"Not applicable: Asian input composition on Windows.",
		"لا ينطبق: خاص بكتابة الأحرف الآسيوية على ويندوز.",
	)),
	("browse", "Browse Mode", False, (
		"Not ported yet: web browse mode and document navigation.",
		"لم يُنقل بعد: نمط التصفح والتنقل في الويب غير منقولين.",
	)),
	("formatting", "Document Formatting", False, (
		"Not ported yet: requires a desktop document model.",
		"لم يُنقل بعد: الإعلان عن التنسيق يحتاج نموذج مستند غير موجود.",
	)),
	("navigation", "Document Navigation", False, (
		"Not ported yet: requires a desktop document model.",
		"لم يُنقل بعد: يحتاج نموذج مستند غير موجود.",
	)),
	("math", "Math Settings", False, (
		"Not ported yet: math content reading is not ported.",
		"لم يُنقل بعد: قراءة المحتوى الرياضي غير منقولة.",
	)),
	("addonStore", "Add-on Store", False, (
		"Not ported yet: update channel and notifications; open Add-on Store from Tools.",
		"لم يُنقل بعد: المتجر عندنا يقرأ القناة الثابتة فقط، بلا إعدادات قناة أو إشعارات تحديث.",
	)),
	("remote", "Remote Access", False, (
		"Not ported yet: Remote Access is not ported.",
		"لم يُنقل بعد: الوصول عن بعد غير منقول.",
	)),
	("ocr", "OCR", True, ("", "")),
	("advanced", "Advanced", False, (
		"Not ported yet: advanced experimental NVDA settings.",
		"لم يُنقل بعد: الإعدادات المتقدمة في NVDA تخصّ التصحيح والتجارب.",
	)),
	("android", "Android & Notifications", True, ("", "")),
]

GENERAL_CONTROLS = [
	("language", "combo", "Language", "language", True),
	("saveConfigurationOnExit", "check", "Save configuration on exit", "saveConfigurationOnExit", True),
	("playStartAndExitSounds", "check", "Play sounds when starting or exiting NVDA", "playStartAndExitSounds", True),
	("diagnosticLogLevel", "combo", "Logging level", "diagnosticLogLevel", True),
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
	("sayAllReadingUnit", "combo", "Say all reads by:", "sayAllReadingUnit", True),
	("reportNormalized", "check", "Report \"Normalized\" when navigating by character", "reportNormalizedForCharacterNavigation", True),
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
	("interruptForChars", "check", "Speech interrupt for typed characters", "speechInterruptForCharacters", True),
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

TOUCH_CONTROLS = [
	("touchLayout", "combo", "Touch gesture layout", "touchLayout", True),
	("touchMode", "combo", "Touch mode", "touchMode", True),
	("swipeDirectionMode", "combo", "Navigation swipe direction", "swipeDirectionMode", True),
	("readStatusBar", "check", "Read status bar", "readStatusBar", True),
	("speakControlTypes", "check", "Speak control types", "speakControlTypes", True),
	("speakPositions", "check", "Speak list and grid item positions", "speakPositions", True),
	("twoFingerDragScroll", "check", "Continuous 2-finger drag scrolling", "twoFingerDragScroll", True),
	("scrollStepMode", "combo", "Gesture scroll step size", "scrollStepMode", True),
	("scrollAnnounceMode", "combo", "Scroll announcement", "scrollAnnounceMode", True),
	("announceDynamicChanges", "check", "Announce dynamic text changes on focus", "announceDynamicChanges", True),
	("singleTapNavBar", "check", "Single-tap activation on navigation bar", "singleTapNavBar", True),
	("keyboardTypingMode", "combo", "On-screen keyboard typing", "keyboardTypingMode", True),
	("passwordEchoStyle", "combo", "Password typing echo", "passwordEchoStyle", True),
]

VISION_CONTROLS = [
	("screenCurtain", "check", "Screen curtain", "screenCurtain", True),
]

OCR_CONTROLS = [
	("ocrLanguage", "combo", "Offline OCR language / script", "ocrLanguage", True),
]

ANDROID_CONTROLS = [
	("notificationSpeechMode", "combo", "Read incoming notifications", "notificationSpeechMode", True),
	("speakNotificationSource", "check", "Speak notification source app", "speakNotificationSource", True),
	("announceTimeOnScreenWake", "combo", "Announce clock when screen wakes", "announceTimeOnScreenWake", True),
	("announceBatteryOnScreenWake", "combo", "Announce battery when screen wakes", "announceBatteryOnScreenWake", True),
]

PANELS = {
	"general": GENERAL_CONTROLS,
	"speech": SPEECH_CONTROLS,
	"privacy": PRIVACY_CONTROLS,
	"vision": VISION_CONTROLS,
	"keyboard": KEYBOARD_CONTROLS,
	"touch": TOUCH_CONTROLS,
	"ocr": OCR_CONTROLS,
	"android": ANDROID_CONTROLS,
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
		reason_text = ""
		if not ported:
			reason_text = _l10n.tr(reason[0], reason[1]) if isinstance(reason, tuple) else reason
		out.append(
			{
				"id": identifier,
				"label": _label(msgid),
				"msgid": msgid,
				"ported": bool(ported),
				"reason": reason_text,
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
		return _l10n.tr("Invalid settings snapshot", "لقطة الإعدادات غير صالحة")
	failures = []
	for key, value in values.items():
		if key == "ok" or key not in _SNAPSHOT_KEYS:
			continue
		result = reader.set_setting(key, value)
		if result != "ok":
			failures.append(key + ": " + str(result))
	if failures:
		_diag.log("settings restore incomplete: " + "; ".join(failures))
		return _l10n.tr("Some settings could not be restored: ", "لم تُرجع كل الإعدادات: ") + "; ".join(failures)
	return "ok"
