"""NVDA's own menu, as this port can offer it.

The structure and every name come from NVDA: the main menu holds Preferences, Tools and Help,
the preferences hold NVDA's settings categories, the tools hold NVDA's tools, and help holds
NVDA's help items. Anything NVDA has that this port cannot do is listed with the reason instead
of being dropped, so the menu never pretends.
"""

import json

import _l10n

# Every item: id, en_title, ar_title, depth, kind, target, en_reason, ar_reason.
# kind is one of: section (open a screen here), command (run a command), info (speak something),
# unavailable (say why), header (a group title).
ITEMS = [
	("menu", "NVDA Menu", "قائمة NVDA", 0, "header", "", "", ""),

	("preferences", "Preferences", "تفضيلات", 1, "header", "preferences", "", ""),
	("settings_general", "General", "عام", 2, "section", "settings_general", "", ""),
	("settings_speech", "Speech", "النُطق", 2, "section", "settings_speech", "", ""),
	("settings_privacy", "Privacy and Security", "الخصوصية والأمان", 2, "section", "settings_privacy", "", ""),
	("settings_gestures", "Input gestures", "تخصيص اختصارات NVDA", 2, "section", "gestures", "", ""),
	("settings_keyboard", "Keyboard", "لوحة المفاتيح", 2, "section", "settings_keyboard", "", ""),
	("settings_braille", "Braille", "الخط البارز Braille", 2, "unavailable", "",
		"Braille output and input are not supported in this Android port.",
		"لا يوجد دعم برايل في هذا المنفذ"),
	("settings_mouse", "Mouse", "الفأرة", 2, "unavailable", "",
		"Android has no desktop mouse; touch exploration is handled by the reader service.",
		"لا فأرة في أندرويد، واللمس يعالجه قارئ الشاشة نفسه"),
	("settings_review", "Review Cursor", "مؤشّر الاستعراض", 2, "unavailable", "",
		"Review cursor settings follow Android accessibility tree navigation here.",
		"مؤشّر استعراض NVDA لم يُنقل؛ التنقل هنا على شجرة إمكانية الوصول في أندرويد"),
	("settings_object", "Object Presentation", "عرض الكائن", 2, "unavailable", "",
		"Object role and state announcements are built natively in Kotlin.",
		"إعدادات عرض الكائن تخصّ ما ينطقه NVDA عن الأدوار والحالات، ولم تُنقل بعد"),
	("settings_browse", "Browse Mode", "نمط التصفح", 2, "unavailable", "",
		"Browse mode for desktop web browsers is not ported yet.",
		"نمط التصفح خاص بمتصفحات الويب على الحاسوب، ولا مقابل له هنا"),
	("settings_formatting", "Document Formatting", "تنسيق المستند", 2, "unavailable", "",
		"Document formatting requires a desktop document model not present here.",
		"الإعلان عن التنسيق يحتاج مستندات مكتبية، وهي خارج نطاق هذا المنفذ"),
	("settings_audio", "Audio", "الصوت", 2, "unavailable", "",
		"Audio ducking and device selection are not ported; audio goes straight to AudioTrack.",
		"خفض الأصوات الأخرى عند النُطق غير منقول؛ مخرج الصوت هنا مباشر إلى AudioTrack"),
	("settings_touch", "Touch Interaction", "التفاعل باللمس", 2, "unavailable", "",
		"Touch gestures are configured under Input Gestures and Android Accessibility.",
		"التفاعل باللمس هنا هو تفاعل أندرويد نفسه، وإعداداته في إعدادات إمكانية الوصول"),
	("settings_advanced", "Advanced", "متقدم", 2, "unavailable", "",
		"Advanced experimental NVDA settings are not ported.",
		"الإعدادات المتقدمة في NVDA تخصّ التصحيح والتجارب، ولم تُنقل"),
	("settings_addonstore", "Add-on store", "مستودع الإضافات", 2, "section", "store", "", ""),

	("tools", "Tools", "أدوات", 1, "header", "", "", ""),
	("tools_log", "View log", "سجل التقارير", 2, "section", "report", "", ""),
	("tools_exportlog", "Export log", "تصدير السجل", 2, "command", "EXPORT_LOG", "", ""),
	("tools_addons", "Manage add-ons", "مدير الإضافات", 2, "section", "addons", "", ""),
	("tools_saveconfig", "Save configuration", "حفظ التعديلات", 2, "command", "SAVE_CONFIGURATION", "", ""),
	("tools_braillekb", "Braille Keyboard", "لوحة مفاتيح برايل", 2, "unavailable", "",
		"Braille support is not available in this port.",
		"لا يوجد دعم برايل في هذا المنفذ"),
	("tools_portable", "Create portable copy", "إنشاء نسخة محمولة", 2, "unavailable", "",
		"Creating a portable copy is for Windows only.",
		"النسخة المحمولة خاصة بـ NVDA على ويندوز، ولا مقابل لها في تطبيق أندرويد"),
	("tools_exit", "Exit", "الخروج من البرنامج", 2, "unavailable", "",
		"Turn the screen reader off from Android Accessibility settings instead.",
		"لا يخرج التطبيق نفسه؛ أوقف قارئ الشاشة من إعدادات إمكانية الوصول"),

	("help", "Help", "مساعدة", 1, "header", "", "", ""),
	("help_guide", "User Guide", "دليل الاستخدام", 2, "unavailable", "",
		"Desktop User Guide HTML pages are not bundled in the Android APK.",
		"دليل الاستخدام ملف صفحات على الحاسوب، ولم يُضمَّن في التطبيق"),
	("help_commands", "Commands Quick Reference", "قائمة مفاتيح الاختصار", 2, "section", "gestures", "", ""),
	("help_whatsnew", "What's New", "سجلّ المستجدات", 2, "unavailable", "",
		"Release notes are not bundled in this APK.",
		"لم يُضمَّن سجلّ المستجدات في التطبيق"),
	("help_about", "About", "نبذة عن البرنامج", 2, "info", "about", "", ""),
]


def menu():
	"""The whole menu as a flat list with a depth, so a phone screen can draw it in order."""
	items = []
	for identifier, en_title, ar_title, depth, kind, target, en_reason, ar_reason in ITEMS:
		items.append(
			{
				"id": identifier,
				"title": _l10n.tr(en_title, ar_title),
				"depth": depth,
				"kind": kind,
				"target": target,
				"reason": _l10n.tr(en_reason, ar_reason) if en_reason or ar_reason else "",
			},
		)
		if identifier == "tools_addons":
			# NVDA puts an add-on's own menu items in the Tools menu, right after the manager.
			for item in _addon_items():
				items.append(
					{
						"id": "addon_" + str(item["id"]),
						"title": item["label"],
						"depth": 2,
						"kind": "command",
						"target": "ADDON_MENU_" + str(item["id"]),
						"reason": "",
					},
				)
	return json.dumps({"items": items})


def _addon_items():
	try:
		import android_menu

		return android_menu.contributions()
	except Exception:
		return []


def about():
	"""What NVDA's about box would say here, in the same words."""
	import platform
	import buildVersion

	parts = [
		_l10n.tr("About NVDA", "نبذة عن البرنامج"),
		_l10n.tr("NVDA version: ", "إصدار NVDA: ") + str(getattr(buildVersion, "version", "?")),
		_l10n.tr("Python: ", "بايثون: ") + platform.python_version(),
	]
	return "\n".join(parts)
