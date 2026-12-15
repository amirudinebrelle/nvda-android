"""Lightweight localization helpers shared by Android-port Python modules."""


def current_language():
	"""Return active NVDA language code (e.g. 'en', 'ar', 'fr'), defaulting to 'en'."""
	try:
		import languageHandler

		lang = languageHandler.getLanguage()
		if lang:
			return str(lang)
	except Exception:
		pass
	try:
		import reader

		return str(getattr(reader, "LOCALE", "en") or "en")
	except Exception:
		return "en"


def is_arabic():
	"""True when the active UI language is Arabic."""
	return current_language().split("_")[0].split("-")[0].lower() == "ar"


def tr(en, ar):
	"""Translate via active NVDA gettext catalog when available, with EN/AR fallback."""
	try:
		import builtins

		gettext_fn = getattr(builtins, "_", None)
		if callable(gettext_fn):
			translated = gettext_fn(en)
			if translated and translated != en:
				return translated
	except Exception:
		pass
	if is_arabic():
		return ar
	return en
