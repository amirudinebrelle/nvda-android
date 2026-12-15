"""NVDA's own menu, as this port can offer it.

The structure and every name come from NVDA: the main menu holds تفضيلات, أدوات and مساعدة, the
preferences hold NVDA's settings categories, the tools hold NVDA's tools, and the help holds
NVDA's help items. Anything NVDA has that this port cannot do is listed with the reason instead
of being dropped, so the menu never pretends.
"""

import json

# Every item: id, title, depth, kind, target, reason.
# kind is one of: section (open a screen here), command (run a command), info (speak something),
# unavailable (say why), header (a group title).
ITEMS = [
	("menu", "قائمة NVDA", 0, "header", "", ""),

	("preferences", "تفضيلات", 1, "header", "preferences", ""),
	("settings_speech", "النُطق", 2, "section", "settings_speech", ""),
	("settings_privacy", "الخصوصية والأمان", 2, "section", "settings_privacy", ""),
	("settings_gestures", "تخصيص اختصارات NVDA", 2, "section", "gestures", ""),
	("settings_keyboard", "لوحة المفاتيح", 2, "section", "settings_keyboard", ""),
	("settings_general", "عام", 2, "unavailable", "",
		"لا توجد إعدادات عامة في هذا المنفذ بعد: NVDA فيها اللغة وحفظ الإعدادات عند الخروج، ولا معنى لها هنا"),
	("settings_braille", "الخط البارز Braille", 2, "unavailable", "",
		"لا يوجد دعم برايل في هذا المنفذ"),
	("settings_mouse", "الفأرة", 2, "unavailable", "",
		"لا فأرة في أندرويد، واللمس يعالجه قارئ الشاشة نفسه"),
	("settings_review", "مؤشّر الاستعراض", 2, "unavailable", "",
		"مؤشّر استعراض NVDA لم يُنقل؛ التنقل هنا على شجرة إمكانية الوصول في أندرويد"),
	("settings_object", "عرض الكائن", 2, "unavailable", "",
		"إعدادات عرض الكائن تخصّ ما ينطقه NVDA عن الأدوار والحالات، ولم تُنقل بعد"),
	("settings_browse", "نمط التصفح", 2, "unavailable", "",
		"نمط التصفح خاص بمتصفحات الويب على الحاسوب، ولا مقابل له هنا"),
	("settings_formatting", "تنسيق المستند", 2, "unavailable", "",
		"الإعلان عن التنسيق يحتاج مستندات مكتبية، وهي خارج نطاق هذا المنفذ"),
	("settings_audio", "الصوت", 2, "unavailable", "",
		"خفض الأصوات الأخرى عند النُطق غير منقول؛ مخرج الصوت هنا مباشر إلى AudioTrack"),
	("settings_touch", "التفاعل باللمس", 2, "unavailable", "",
		"التفاعل باللمس هنا هو تفاعل أندرويد نفسه، وإعداداته في إعدادات إمكانية الوصول"),
	("settings_advanced", "متقدم", 2, "unavailable", "",
		"الإعدادات المتقدمة في NVDA تخصّ التصحيح والتجارب، ولم تُنقل"),
	("settings_addonstore", "مستودع الإضافات", 2, "section", "store", ""),

	("tools", "أدوات", 1, "header", "", ""),
	("tools_log", "سجل التقارير", 2, "section", "report", ""),
	("tools_exportlog", "تصدير السجل", 2, "command", "EXPORT_LOG", ""),
	("tools_addons", "مدير الإضافات", 2, "section", "addons", ""),
	("tools_saveconfig", "حفظ التعديلات", 2, "command", "SAVE_CONFIGURATION", ""),
	("tools_braillekb", "لوحة مفاتيح برايل", 2, "unavailable", "", "لا يوجد دعم برايل في هذا المنفذ"),
	("tools_portable", "إنشاء نسخة محمولة", 2, "unavailable", "",
		"النسخة المحمولة خاصة بـ NVDA على ويندوز، ولا مقابل لها في تطبيق أندرويد"),
	("tools_exit", "الخروج من البرنامج", 2, "unavailable", "",
		"لا يخرج التطبيق نفسه؛ أوقف قارئ الشاشة من إعدادات إمكانية الوصول"),

	("help", "مساعدة", 1, "header", "", ""),
	("help_guide", "دليل الاستخدام", 2, "unavailable", "",
		"دليل الاستخدام ملف صفحات على الحاسوب، ولم يُضمَّن في التطبيق"),
	("help_commands", "قائمة مفاتيح الاختصار", 2, "section", "gestures", ""),
	("help_whatsnew", "سجلّ المستجدات", 2, "unavailable", "", "لم يُضمَّن سجلّ المستجدات في التطبيق"),
	("help_about", "نبذة عن البرنامج", 2, "info", "about", ""),
]


def menu():
	"""The whole menu as a flat list with a depth, so a phone screen can draw it in order."""
	items = []
	for identifier, title, depth, kind, target, reason in ITEMS:
		items.append(
			{
				"id": identifier,
				"title": title,
				"depth": depth,
				"kind": kind,
				"target": target,
				"reason": reason,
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
		"نبذة عن البرنامج",
		"إصدار NVDA: " + str(getattr(buildVersion, "version", "?")),
		"بايثون: " + platform.python_version(),
	]
	return "\n".join(parts)
