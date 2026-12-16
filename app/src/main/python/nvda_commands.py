"""The commands a gesture can run, named the way NVDA names them.

The identifiers are internal; every label the user hears comes from NVDA's own Arabic wording
where NVDA has the command, and from this port's wording in NVDA's register where it does not.
Where the command needs an Android call, the work is done by ReaderBridge on the Kotlin side;
where NVDA itself can do it, NVDA does it here.
"""

import json
import traceback

import _diag
import _l10n
from java import jclass

# id, en_label, ar_label, source ("nvda" or "port").
COMMANDS = [
	("PREVIOUS", "Moves to previous object", "تحريك مؤشر NVDA إلى الكائن السابق", "nvda"),
	("NEXT", "Moves to next object", "تحريك مؤشر NVDA إلى الكائن التالي", "nvda"),
	("FIRST_IN_SCREEN", "Move to first item on screen", "الانتقال إلى أول عنصر في الشاشة", "port"),
	("LAST_IN_SCREEN", "Move to last item on screen", "الانتقال إلى آخر عنصر في الشاشة", "port"),
	("PREV_CONTAINER", "Move to previous container", "الانتقال إلى الحاوية السابقة", "port"),
	("NEXT_CONTAINER", "Move to next container", "الانتقال إلى الحاوية التالية", "port"),
	("PREVIOUS_WINDOW", "Move to previous window", "الانتقال إلى النافذة السابقة", "port"),
	("NEXT_WINDOW", "Move to next window", "الانتقال إلى النافذة التالية", "port"),
	("PERFORM_CLICK", "Performs default action on current item", "تنفيذ الإجراء الافتراضي على العنصر الحالي", "nvda"),
	("PERFORM_DOUBLE_CLICK", "Double tap current item", "النقر مرتين على العنصر الحالي", "port"),
	("PERFORM_LONG_CLICK", "Double tap and hold current item", "النقر المطوّل على العنصر الحالي", "port"),
	("READ_FROM_TOP", "Say all from top", "القراءة المتصلة من الأعلى", "nvda"),
	("SAY_ALL_FROM_CURRENT", "Say all", "القراءة المتصلة", "nvda"),
	("REVIEW_PREV_CHAR", "Moves review cursor to previous character", "النقل إلى الحرف السابق في المراجعة", "port"),
	("REVIEW_NEXT_CHAR", "Moves review cursor to next character", "النقل إلى الحرف التالي في المراجعة", "port"),
	("REVIEW_PREV_WORD", "Moves review cursor to previous word", "النقل إلى الكلمة السابقة في المراجعة", "port"),
	("REVIEW_NEXT_WORD", "Moves review cursor to next word", "النقل إلى الكلمة التالية في المراجعة", "port"),
	("REVIEW_PREV_LINE", "Moves review cursor to previous line", "النقل إلى السطر السابق في المراجعة", "port"),
	("REVIEW_NEXT_LINE", "Moves review cursor to next line", "النقل إلى السطر التالي في المراجعة", "port"),
	("REVIEW_CURRENT_LINE", "Reports current line in review", "الإعلان عن سطر المراجعة الحالي", "port"),
	("REVIEW_CURRENT_WORD", "Report current word in review", "الإعلان عن الكلمة الحالية في المراجعة", "nvda"),
	("REVIEW_NEXT_MODE", "Switches to next review mode", "التبديل إلى وضع المراجعة التالي", "port"),
	("REVIEW_PREV_MODE", "Switches to previous review mode", "التبديل إلى وضع المراجعة السابق", "port"),
	("REPORT_FOCUS", "Reports focus", "الإبلاغ عن التركيز الحالي", "nvda"),
	("READ_CLIPBOARD", "Reads clipboard text", "قراءة نص الحافظة", "nvda"),
	("EXPORT_LOG", "Export diagnostic log to Downloads", "تصدير السجل إلى مجلد التنزيلات", "port"),
	("COPY_LAST_SPOKEN", "Copy last spoken text to clipboard", "نسخ آخر ما نُطق إلى الحافظة", "nvda"),
	("READ_CURRENT_LINE", "Reads current line", "قراءة السطر الحالي", "nvda"),
	("READ_SELECTION", "Reads current selection", "قراءة التحديد الحالي", "nvda"),
	("READ_FROM_CURRENT", "Read current item", "قراءة العنصر الحالي", "port"),
	("REPEAT_LAST_PHRASE", "Repeat last spoken phrase", "إعادة قراءة آخر رسالة منطوقة", "nvda"),
	("SPELL_LAST_PHRASE", "Spell last spoken phrase", "تهجئة آخر رسالة منطوقة", "port"),
	("PAUSE_OR_RESUME_FEEDBACK", "Pause or resume speech feedback", "إيقاف النُطق مؤقتاً أو استئنافه", "port"),
	("CYCLE_SPEECH_MODE", "Cycles speech mode", "التنقل بين أوضاع النطق", "nvda"),
	("TOGGLE_VOICE_FEEDBACK", "Toggle voice feedback", "تفعيل النُطق أو تعطيله", "port"),
	("CYCLE_TOUCH_MODE", "Cycle touch mode", "تبديل وضع اللمس", "nvda"),
	("CYCLE_TOUCH_LAYOUT", "Toggle touch gesture layout", "تبديل تخطيط إيماءات اللمس", "port"),
	("SELECT_NEXT_SETTING", "Select next reading control", "اختيار الإعداد التالي في حلقة الإعدادات", "port"),
	("SELECT_PREVIOUS_SETTING", "Select previous reading control", "اختيار الإعداد السابق في حلقة الإعدادات", "port"),
	("SELECTED_SETTING_NEXT_ACTION", "Adjust current reading control forward", "الإجراء التالي للإعداد المحدد", "port"),
	("SELECTED_SETTING_PREVIOUS_ACTION", "Adjust current reading control backward", "الإجراء السابق للإعداد المحدد", "port"),
	("ENABLE_PASS_THROUGH", "Pass next gesture through to system", "تفعيل تمرير الإيماءة التالية للنظام", "port"),
	("TOGGLE_SCREEN_CURTAIN", "Toggle screen curtain", "تشغيل ستارة الشاشة أو إيقافها", "port"),
	("OCR_CURRENT_ITEM", "Recognize text in focused item (OCR)", "التعرّف الضوئي على نص العنصر الحالي", "port"),
	("OCR_SCREEN", "Recognize text on entire screen (OCR)", "التعرّف الضوئي على نص الشاشة بالكامل", "port"),
	("INSPECT_UI_TREE", "Inspect full UI tree and save to log", "فحص شجرة الواجهة بالكامل وحفظها في السجل", "port"),
	("SCROLL_FORWARD", "Scroll forward", "التمرير للأمام", "nvda"),
	("SCROLL_BACK", "Scroll back", "التمرير للخلف", "nvda"),
	("SCROLL_UP", "Scroll up", "التمرير للأعلى", "port"),
	("SCROLL_DOWN", "Scroll down", "التمرير للأسفل", "port"),
	("SCROLL_LEFT", "Scroll left", "التمرير لليمين", "port"),
	("SCROLL_RIGHT", "Scroll right", "التمرير لليسار", "port"),
	("TOGGLE_SLOW_SCROLL_FORWARD", "Continuous slow scroll forward", "التمرير التلقائي البطيء للأمام", "port"),
	("TOGGLE_SLOW_SCROLL_BACKWARD", "Continuous slow scroll backward", "التمرير التلقائي البطيء للخلف", "port"),
	("HOME", "Home", "الرئيسية", "port"),
	("BACK", "Back", "الرجوع", "port"),
	("OVERVIEW", "Overview", "التطبيقات الأخيرة", "port"),
	("NOTIFICATIONS", "Notifications", "لوحة الإشعارات", "port"),
	("QUICK_SETTINGS", "Quick Settings", "الإعدادات السريعة", "port"),
	("ANNOUNCE_CURRENT_TIME_AND_DATE", "Announce current time and date", "الإعلان عن الوقت والتاريخ", "port"),
	("ANNOUNCE_BATTERY_STATE", "Announce battery status", "الإعلان عن حالة البطارية", "port"),
	("ANNOUNCE_CURRENT_TITLE", "Announce current window title", "الإعلان عن عنوان النافذة الحالية", "port"),
	("INCREASE_VOLUME", "Increase volume", "رفع الصوت", "nvda"),
	("DECREASE_VOLUME", "Decrease volume", "خفض الصوت", "nvda"),
	("COPY", "Copy", "نسخ", "nvda"),
	("CUT", "Cut", "قص", "nvda"),
	("PASTE", "Paste", "لصق", "nvda"),
	("SAVE_CONFIGURATION", "Save configuration", "حفظ التعديلات", "nvda"),
	("OPEN_NVDA_MENU", "Shows the NVDA menu", "إظهار قائمة NVDA", "nvda"),
]

_BY_ID = {command[0]: command for command in COMMANDS}


def _android(action):
	try:
		return bool(jclass("org.talkingeye.nvda.ReaderBridge").run(action))
	except Exception:
		_diag.log("ReaderBridge." + str(action) + " failed: " + traceback.format_exc())
		return False


def _pause_or_resume():
	"""NVDA's own speech pause, not an Android call."""
	try:
		import reader

		reader.toggle_pause()
		return True
	except Exception:
		_diag.log("pause failed: " + traceback.format_exc())
		return False


def _save_configuration():
	"""NVDA's own save, the same one its Tools menu item calls."""
	try:
		import config

		config.conf.save()
		return True
	except Exception:
		_diag.log("save configuration failed: " + traceback.format_exc())
		return False


def _cycle_speech_mode():
	"""NVDA's NVDA+s: step to the next speech mode and say which one is now active.

	The mode names are NVDA's own Arabic strings, and the announcement goes through the speech
	layer after the mode changed, so the new mode is the one that says its own name.
	"""
	try:
		import speech_settings

		name = speech_settings.cycle_speech_mode()
		import reader

		reader.on_focus(speech_settings.speech_mode_label(name), on_demand=True)
		return True
	except Exception:
		_diag.log("cycle speech mode failed: " + traceback.format_exc())
		return False


def _review_content():
	"""Ask the accessibility service for the text on screen, in reading order.

	Updates cached review pieces only when screen content actually changes so the cursor
	position is preserved across consecutive review commands.
	"""
	try:
		from java import jclass

		payload = jclass("org.talkingeye.nvda.ReaderBridge").reviewContent()
		if isinstance(payload, str) and payload.strip() and payload.strip() != "[]":
			import review_cursor

			review_cursor.set_content(payload)
	except Exception:
		_diag.log("review content failed: " + traceback.format_exc())


def _review_move(unit, forward=True):
	try:
		_review_content()
		import review_cursor
		import reader

		reader.on_focus(review_cursor.move(unit, forward), on_demand=True)
		return True
	except Exception:
		_diag.log("review move failed: " + traceback.format_exc())
		return False


def _review_report(unit="line"):
	try:
		_review_content()
		import review_cursor
		import reader

		text = review_cursor.report(unit) if unit != "line" else review_cursor.report_current()
		reader.on_focus(text, on_demand=True)
		return True
	except Exception:
		_diag.log("review report failed: " + traceback.format_exc())
		return False


def _review_mode(forward=True):
	try:
		import review_cursor
		import reader
		import json as _json

		review_cursor.next_mode(forward)
		mode = _json.loads(review_cursor.state()).get("mode", "")
		labels = {
			"object": _l10n.tr("Object review", "مراجعة الكائن"),
			"document": _l10n.tr("Document review", "مراجعة المستند"),
			"screen": _l10n.tr("Screen review", "مراجعة الشاشة"),
		}
		reader.on_focus(labels.get(mode, mode), on_demand=True)
		return True
	except Exception:
		_diag.log("review mode failed: " + traceback.format_exc())
		return False


_NVDA_SIDE = {
	"PAUSE_OR_RESUME_FEEDBACK": _pause_or_resume,
	"CYCLE_SPEECH_MODE": _cycle_speech_mode,
	"REVIEW_PREV_CHAR": lambda: _review_move("character", False),
	"REVIEW_NEXT_CHAR": lambda: _review_move("character", True),
	"REVIEW_PREV_WORD": lambda: _review_move("word", False),
	"REVIEW_NEXT_WORD": lambda: _review_move("word", True),
	"REVIEW_PREV_LINE": lambda: _review_move("line", False),
	"REVIEW_NEXT_LINE": lambda: _review_move("line", True),
	"REVIEW_CURRENT_LINE": _review_report,
	"REVIEW_CURRENT_WORD": lambda: _review_report("word"),
	"REVIEW_NEXT_MODE": lambda: _review_mode(True),
	"REVIEW_PREV_MODE": lambda: _review_mode(False),
	"SAVE_CONFIGURATION": _save_configuration,
}


def commands():
	"""Every command, ready for the assignment screen."""
	out = []
	for identifier, en_label, ar_label, source in COMMANDS:
		out.append(
			{
				"id": identifier,
				"label": _l10n.tr(en_label, ar_label),
				"source": source,
				"available": True,
			},
		)
	return out


def describe():
	return json.dumps({"commands": commands()})


def run_command(identifier):
	"""Run one command. NVDA does it where NVDA can; otherwise ReaderBridge does the Android part."""
	identifier = str(identifier)
	if identifier.startswith("ADDON_MENU_"):
		# An item an add-on put in the Tools menu: run the handler it bound to that item.
		try:
			import android_menu

			done = android_menu.invoke(identifier[len("ADDON_MENU_") :])
		except Exception:
			_diag.log("add-on menu item failed: " + identifier)
			return "failed"
		_diag.log("command " + identifier + " done=" + str(done))
		return "ok" if done else "failed"
	if identifier not in _BY_ID:
		_diag.log("unknown command: " + identifier)
		return "unknown command: " + identifier
	handler = _NVDA_SIDE.get(identifier)
	done = handler() if handler is not None else _android(identifier)
	_diag.log("command " + identifier + " done=" + str(done))
	return "ok" if done else "failed"
