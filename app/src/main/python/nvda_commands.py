"""The commands a gesture can run, named the way NVDA names them.

The identifiers are internal; every label the user hears comes from NVDA's own Arabic wording
where NVDA has the command, and from this port's wording in NVDA's register where it does not.
Where the command needs an Android call, the work is done by ReaderBridge on the Kotlin side;
where NVDA itself can do it, NVDA does it here.
"""

import json
import traceback

import _diag
from java import jclass

# id, label, where it comes from ("nvda" or "port"), and what it does on this port.
COMMANDS = [
	("PREVIOUS", "تحريك مؤشر NVDA إلى الكائن السابق", "nvda"),
	("NEXT", "تحريك مؤشر NVDA إلى الكائن التالي", "nvda"),
	("FIRST_IN_SCREEN", "الانتقال إلى أول عنصر في الشاشة", "port"),
	("LAST_IN_SCREEN", "الانتقال إلى آخر عنصر في الشاشة", "port"),
	("PREV_CONTAINER", "الانتقال إلى الحاوية السابقة", "port"),
	("NEXT_CONTAINER", "الانتقال إلى الحاوية التالية", "port"),
	("PREVIOUS_WINDOW", "الانتقال إلى النافذة السابقة", "port"),
	("NEXT_WINDOW", "الانتقال إلى النافذة التالية", "port"),
	("PERFORM_CLICK", "تنفيذ الإجراء الافتراضي على العنصر الحالي", "nvda"),
	("PERFORM_DOUBLE_CLICK", "النقر مرتين على العنصر الحالي", "port"),
	("PERFORM_LONG_CLICK", "النقر المطوّل على العنصر الحالي", "port"),
	("READ_FROM_TOP", "القراءة المتصلة من الأعلى", "nvda"),
	("SAY_ALL_FROM_CURRENT", "القراءة المتصلة", "nvda"),
	("REVIEW_PREV_CHAR", "النقل إلى الحرف السابق في المراجعة", "port"),
	("REVIEW_NEXT_CHAR", "النقل إلى الحرف التالي في المراجعة", "port"),
	("REVIEW_PREV_WORD", "النقل إلى الكلمة السابقة في المراجعة", "port"),
	("REVIEW_NEXT_WORD", "النقل إلى الكلمة التالية في المراجعة", "port"),
	("REVIEW_PREV_LINE", "النقل إلى السطر السابق في المراجعة", "port"),
	("REVIEW_NEXT_LINE", "النقل إلى السطر التالي في المراجعة", "port"),
	("REVIEW_CURRENT_LINE", "الإعلان عن سطر المراجعة الحالي", "port"),
	("REVIEW_NEXT_MODE", "التبديل إلى وضع المراجعة التالي", "port"),
	("REVIEW_PREV_MODE", "التبديل إلى وضع المراجعة السابق", "port"),
	("REPORT_FOCUS", "الإبلاغ عن التركيز الحالي", "nvda"),
	("READ_CLIPBOARD", "قراءة نص الحافظة", "nvda"),
	("EXPORT_LOG", "تصدير السجل إلى مجلد التنزيلات", "port"),
	("COPY_LAST_SPOKEN", "نسخ آخر ما نُطق إلى الحافظة", "nvda"),
	("READ_CURRENT_LINE", "قراءة السطر الحالي", "nvda"),
	("READ_SELECTION", "قراءة التحديد الحالي", "nvda"),
	("READ_FROM_CURRENT", "قراءة العنصر الحالي", "port"),
	("REPEAT_LAST_PHRASE", "إعادة قراءة آخر رسالة منطوقة", "nvda"),
	("SPELL_LAST_PHRASE", "تهجئة آخر رسالة منطوقة", "port"),
	("PAUSE_OR_RESUME_FEEDBACK", "إيقاف النُطق مؤقتاً أو استئنافه", "port"),
	("CYCLE_SPEECH_MODE", "التنقل بين أوضاع النطق", "nvda"),
	("TOGGLE_VOICE_FEEDBACK", "تفعيل النُطق أو تعطيله", "port"),
	("SELECT_NEXT_SETTING", "اختيار الإعداد التالي في حلقة الإعدادات", "port"),
	("SELECT_PREVIOUS_SETTING", "اختيار الإعداد السابق في حلقة الإعدادات", "port"),
	("SELECTED_SETTING_NEXT_ACTION", "الإجراء التالي للإعداد المحدد", "port"),
	("SELECTED_SETTING_PREVIOUS_ACTION", "الإجراء السابق للإعداد المحدد", "port"),
	("ENABLE_PASS_THROUGH", "تفعيل تمرير الإيماءة التالية للنظام", "port"),
	("SCROLL_FORWARD", "التمرير للأمام", "nvda"),
	("SCROLL_BACK", "التمرير للخلف", "nvda"),
	("SCROLL_UP", "التمرير للأعلى", "port"),
	("SCROLL_DOWN", "التمرير للأسفل", "port"),
	("SCROLL_LEFT", "التمرير لليمين", "port"),
	("SCROLL_RIGHT", "التمرير لليسار", "port"),
	("HOME", "الرئيسية", "port"),
	("BACK", "الرجوع", "port"),
	("OVERVIEW", "التطبيقات الأخيرة", "port"),
	("NOTIFICATIONS", "لوحة الإشعارات", "port"),
	("QUICK_SETTINGS", "الإعدادات السريعة", "port"),
	("ANNOUNCE_CURRENT_TIME_AND_DATE", "الإعلان عن الوقت والتاريخ", "port"),
	("ANNOUNCE_BATTERY_STATE", "الإعلان عن حالة البطارية", "port"),
	("ANNOUNCE_CURRENT_TITLE", "الإعلان عن عنوان النافذة الحالية", "port"),
	("INCREASE_VOLUME", "رفع الصوت", "nvda"),
	("DECREASE_VOLUME", "خفض الصوت", "nvda"),
	("COPY", "نسخ", "nvda"),
	("CUT", "قص", "nvda"),
	("PASTE", "لصق", "nvda"),
	("SAVE_CONFIGURATION", "حفظ التعديلات", "nvda"),
	("OPEN_NVDA_MENU", "إظهار قائمة NVDA", "nvda"),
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


def _review_report():
	try:
		_review_content()
		import review_cursor
		import reader

		reader.on_focus(review_cursor.report_current(), on_demand=True)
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
		labels = {"object": "مراجعة الكائن", "document": "مراجعة المستند", "screen": "مراجعة الشاشة"}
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
	"REVIEW_NEXT_MODE": lambda: _review_mode(True),
	"REVIEW_PREV_MODE": lambda: _review_mode(False),
	"SAVE_CONFIGURATION": _save_configuration,
}


def commands():
	"""Every command, ready for the assignment screen."""
	out = []
	for identifier, label, source in COMMANDS:
		out.append(
			{
				"id": identifier,
				"label": label,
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
