"""The speech settings NVDA owns that the Android screen can also change.

Everything here goes through NVDA's own modules: the synthesizer driver for voice, variant,
rate, rate boost, pitch, inflection and volume; config.conf for the values NVDA keeps in
config; speechDictHandler for the three speech dictionaries; characterProcessing for symbol
pronunciation. Nothing is stored a second time on the Android side, so the reader and the
screen can never disagree.
"""

import json
import os
import traceback

import _diag

DICTIONARY_KINDS = ("default", "voice", "temp")


def _log(text):
	_diag.log(text)


def _synth():
	import synthDriverHandler

	return synthDriverHandler.getSynth()


def _synthConfig():
	"""NVDA keeps the capital and spelling options in the per-synthesizer section."""
	import config

	synth = _synth()
	if synth is None:
		raise RuntimeError("no synthesizer")
	return config.conf["speech"][synth.name]


def describe():
	"""The extra speech settings, ready to be JSON-encoded for the screen."""
	out = {
		"variant": "",
		"variants": [],
		"rateBoost": False,
		"inflection": 50,
		"spelling": True,
		"capPitch": 30,
		"dictionaries": [],
	}
	try:
		synth = _synth()
	except Exception:
		synth = None
		_log("speech settings: no synthesizer: " + traceback.format_exc())
	if synth is not None:
		try:
			if synth.isSupported("variant"):
				out["variant"] = getattr(synth, "variant", "") or ""
				out["variants"] = [
					[identifier, info.displayName] for identifier, info in synth.availableVariants.items()
				]
		except Exception:
			_log("speech settings: variant: " + traceback.format_exc())
		try:
			if synth.isSupported("rateBoost"):
				out["rateBoost"] = bool(synth.rateBoost)
		except Exception:
			_log("speech settings: rate boost: " + traceback.format_exc())
		try:
			if synth.isSupported("inflection"):
				out["inflection"] = int(synth.inflection)
		except Exception:
			_log("speech settings: inflection: " + traceback.format_exc())
		try:
			synthConfig = _synthConfig()
			out["spelling"] = bool(synthConfig["useSpellingFunctionality"])
			out["capPitch"] = int(synthConfig["capPitchChange"])
			out["sayCap"] = bool(synthConfig["sayCapForCapitals"])
			out["beepCaps"] = bool(synthConfig["beepForCapitals"])
		except Exception:
			_log("speech settings: capital options: " + traceback.format_exc())
	try:
		out["dictionaries"] = [
			{
				"kind": kind,
				"name": _definition(kind).displayName or kind,
				"enabled": bool(_definition(kind).enabled),
				"count": len(_definition(kind).dictionary),
			}
			for kind in DICTIONARY_KINDS
		]
	except Exception:
		_log("speech settings: dictionaries: " + traceback.format_exc())
	# The six speech settings NVDA documents in its Speech settings chapter. Each one is read
	# from the same config key NVDA's own speech code reads, so what the screen shows is what
	# the reader does.
	try:
		import config

		out["reportLanguage"] = bool(config.conf["speech"]["reportLanguage"])
		out["reportNotSupportedLanguage"] = str(config.conf["speech"]["reportNotSupportedLanguage"])
		out["delayedCharacterDescriptions"] = bool(config.conf["speech"]["delayedCharacterDescriptions"])
		out["cldrData"] = "cldr" in list(config.conf["speech"]["symbolDictionaries"])
		out["modernRegex"] = _featureFlag("speechDictsUseModernRegex")
	except Exception:
		_log("speech settings: language and character settings: " + traceback.format_exc())
	try:
		out["speechMode"] = speech_mode()
		out["speechModes"] = available_speech_modes()
	except Exception:
		_log("speech settings: speech modes: " + traceback.format_exc())
	return out


def set_value(name, value):
	"""Change one of the extra speech settings. Returns "ok" or an error text."""
	try:
		import config

		synth = _synth()
		if name == "variant":
			if synth is None or not synth.isSupported("variant"):
				return "no variant support"
			synth.variant = str(value)
		elif name == "rateBoost":
			if synth is None or not synth.isSupported("rateBoost"):
				return "no rate boost support"
			synth.rateBoost = bool(value)
		elif name == "inflection":
			if synth is None or not synth.isSupported("inflection"):
				return "no inflection support"
			synth.inflection = int(value)
		elif name in ("spelling", "capPitch", "sayCap", "beepCaps"):
			synthConfig = _synthConfig()
			if name == "spelling":
				synthConfig["useSpellingFunctionality"] = bool(value)
			elif name == "capPitch":
				synthConfig["capPitchChange"] = int(value)
			elif name == "sayCap":
				synthConfig["sayCapForCapitals"] = bool(value)
			else:
				synthConfig["beepForCapitals"] = bool(value)
		elif name == "reportLanguage":
			config.conf["speech"]["reportLanguage"] = bool(value)
		elif name == "reportNotSupportedLanguage":
			choice = str(value)
			if choice not in REPORT_NOT_SUPPORTED:
				return "unknown report option: " + choice
			config.conf["speech"]["reportNotSupportedLanguage"] = choice
		elif name == "delayedCharacterDescriptions":
			config.conf["speech"]["delayedCharacterDescriptions"] = bool(value)
		elif name == "speechMode":
			return set_speech_mode(str(value))
		elif name == "cldrData":
			_setCldrData(bool(value))
		elif name == "modernRegex":
			_setFeatureFlag("speechDictsUseModernRegex", bool(value))
		elif name == "dictionaryEnabled":
			kind, enabled = value
			definition = _definition(str(kind))
			names = list(config.conf["speech"]["speechDictionaries"])
			if bool(enabled) and definition.name not in names:
				names.append(definition.name)
			elif not bool(enabled) and definition.name in names:
				names.remove(definition.name)
			config.conf["speech"]["speechDictionaries"] = names
		else:
			return "unknown speech setting: " + str(name)
		config.conf.save()
		_log("speech setting %s=%r ok" % (name, value))
		return "ok"
	except Exception:
		_log("speech setting %s=%r failed: %s" % (name, value, traceback.format_exc()))
		return "ERROR: " + traceback.format_exc()


# --- speech dictionaries -------------------------------------------------


def _definition(kind):
	from speechDictHandler import definitions
	from speechDictHandler.types import DictionaryType

	if not definitions._speechDictDefinitions:
		# Nothing has asked for a dictionary yet, so load them the way NVDA does at startup.
		definitions._addSpeechDictionaries()

	mapping = {
		"default": DictionaryType.DEFAULT,
		"voice": DictionaryType.VOICE,
		"temp": DictionaryType.TEMP,
	}
	return definitions.getDictionaryDefinition(mapping[kind])


def dictionary(kind):
	"""Every entry of one dictionary, as the screen shows them."""
	kind = str(kind)
	try:
		definition = _definition(kind)
		entries = []
		for index, entry in enumerate(definition.dictionary):
			entries.append(
				{
					"index": index,
					"pattern": entry.pattern,
					"replacement": entry.replacement,
					"comment": entry.comment,
					"type": int(entry.type),
					"caseSensitive": bool(entry.caseSensitive),
				},
			)
		return json.dumps(
			{
				"kind": kind,
				"name": definition.displayName or kind,
				"enabled": bool(definition.enabled),
				"readOnly": bool(definition.readOnly),
				"path": definition.path or "",
				"entries": entries,
			},
		)
	except Exception:
		_log("dictionary(%s) failed: %s" % (kind, traceback.format_exc()))
		return json.dumps({"kind": kind, "entries": [], "error": traceback.format_exc()})


def _entryFrom(value):
	from speechDictHandler.types import EntryType, SpeechDictEntry

	if isinstance(value, str):
		# The screen hands the entry over as JSON, which survives the trip from Kotlin intact.
		value = json.loads(value)

	return SpeechDictEntry(
		pattern=str(value.get("pattern", "")),
		replacement=str(value.get("replacement", "")),
		comment=str(value.get("comment", "")),
		caseSensitive=bool(value.get("caseSensitive", True)),
		type=EntryType(int(value.get("type", 0))),
	)


def save_dictionary_entry(kind, index, value):
	"""Add an entry (index below zero) or replace one. Returns "ok" or an error text."""
	kind = str(kind)
	try:
		definition = _definition(kind)
		entry = _entryFrom(value)
		if not entry.pattern:
			return "pattern is empty"
		index = int(index)
		if index < 0:
			definition.dictionary.append(entry)
		else:
			definition.dictionary[index] = entry
		definition.dictionary.save()
		_log("dictionary %s entry %r saved" % (kind, entry.pattern))
		return "ok"
	except Exception:
		_log("dictionary %s save failed: %s" % (kind, traceback.format_exc()))
		return "ERROR: " + traceback.format_exc()


def delete_dictionary_entry(kind, index):
	kind = str(kind)
	try:
		definition = _definition(kind)
		index = int(index)
		if 0 <= index < len(definition.dictionary):
			del definition.dictionary[index]
			definition.dictionary.save()
			_log("dictionary %s entry %d removed" % (kind, index))
		return "ok"
	except Exception:
		_log("dictionary %s delete failed: %s" % (kind, traceback.format_exc()))
		return "ERROR: " + traceback.format_exc()


def dictionary_types():
	"""The entry types NVDA offers, in its own order, with its own names."""
	from speechDictHandler.types import EntryType

	labels = EntryType.ANYWHERE._displayStringLabels
	return [[int(kind), label] for kind, label in labels.items()]


# --- punctuation and symbol pronunciation --------------------------------


def _symbolProcessor():
	import characterProcessing
	import languageHandler

	locale = None
	try:
		locale = languageHandler.getLanguage()
	except Exception:
		pass
	return characterProcessing.SpeechSymbolProcessor(locale or "ar")


def search_symbols(query, limit=60):
	"""Find symbols by name, character or replacement, so the screen can show a short list."""
	try:
		processor = _symbolProcessor()
		query = str(query or "").strip().lower()
		found = []
		for identifier, symbol in processor.computedSymbols.items():
			haystack = " ".join(
				part for part in (identifier, symbol.replacement or "", symbol.displayName or "") if part
			).lower()
			if query and query not in haystack:
				continue
			found.append(
				{
					"identifier": identifier,
					"replacement": symbol.replacement or "",
					"level": int(symbol.level or 0),
					"displayName": symbol.displayName or "",
				},
			)
			if len(found) >= int(limit):
				break
		return json.dumps({"query": query, "symbols": found, "total": len(processor.computedSymbols)})
	except Exception:
		_log("search_symbols failed: " + traceback.format_exc())
		return json.dumps({"query": query, "symbols": [], "error": traceback.format_exc()})


def save_symbol(identifier, replacement, level):
	"""Change one symbol's spoken replacement and level, and save it for this user."""
	try:
		import characterProcessing

		processor = _symbolProcessor()
		identifier = str(identifier)
		symbol = characterProcessing.SpeechSymbol(
			identifier,
			replacement=str(replacement),
			level=int(level),
		)
		changed = processor.updateSymbol(symbol)
		processor.userSymbols.save()
		characterProcessing.clearSpeechSymbols()
		_log("symbol %r saved: replacement=%r level=%r changed=%r" % (identifier, replacement, level, changed))
		return "ok"
	except Exception:
		_log("save_symbol failed: " + traceback.format_exc())
		return "ERROR: " + traceback.format_exc()


def delete_symbol(identifier):
	try:
		import characterProcessing

		processor = _symbolProcessor()
		identifier = str(identifier)
		symbol = characterProcessing.SpeechSymbol(identifier)
		processor.deleteSymbol(symbol)
		processor.userSymbols.save()
		characterProcessing.clearSpeechSymbols()
		_log("symbol %r removed from the user dictionary" % (identifier,))
		return "ok"
	except Exception:
		_log("delete_symbol failed: " + traceback.format_exc())
		return "ERROR: " + traceback.format_exc()


def symbol_levels():
	"""The levels a symbol can be spoken at, with NVDA's own translated names."""
	import characterProcessing

	return {
		"levels": [
			[int(level), characterProcessing.SPEECH_SYMBOL_LEVEL_LABELS[level]]
			for level in characterProcessing.CONFIGURABLE_SPEECH_SYMBOL_LEVELS
		],
		"preserves": [
			[int(mode), characterProcessing.SPEECH_SYMBOL_PRESERVE_LABELS[mode]]
			for mode in characterProcessing.SPEECH_SYMBOL_PRESERVES
		],
	}


# --- the six settings that need more than a config key --------------------

SPEECH_MODES = ("talk", "beeps", "off", "onDemand")
"""NVDA's speech modes, by the names its own SpeechMode enum uses."""

REPORT_NOT_SUPPORTED = ("speech", "beep", "off")
"""The three options NVDA offers for reporting an unsupported language."""


def _featureFlag(name):
	"""Read one of NVDA's BoolFlag feature flags as a plain bool."""
	try:
		import config

		raw = config.conf["featureFlag"][name]
	except Exception:
		_log("feature flag %s read failed: %s" % (name, traceback.format_exc()))
		return False
	text = str(getattr(raw, "name", raw)).upper()
	return text in ("ENABLED", "TRUE", "1")


def _setFeatureFlag(name, enabled):
	"""Write one BoolFlag feature flag.

	NVDA's config validator wants the string form ("enabled"/"disabled"); handing it the enum
	itself raises ValidateError, which is what the first attempt did.
	"""
	import config

	config.conf["featureFlag"][name] = "enabled" if enabled else "disabled"


def _setCldrData(enabled):
	"""Include or drop the Unicode Consortium (CLDR) symbol dictionaries.

	NVDA keeps this as the "cldr" entry of speech.symbolDictionaries, and its own
	characterProcessing reloads the symbol tables when that list changes; a direct write here
	does not go through a profile switch, so the cache is cleared by hand.
	"""
	import config
	import characterProcessing

	names = [str(item) for item in config.conf["speech"]["symbolDictionaries"]]
	if enabled and "cldr" not in names:
		names.append("cldr")
	elif not enabled:
		names = [item for item in names if item != "cldr"]
	config.conf["speech"]["symbolDictionaries"] = names
	characterProcessing.clearSpeechSymbols()


def speech_mode():
	"""The current speech mode, by NVDA's own name for it."""
	import speech

	return speech.getState().speechMode.name


def speech_mode_label(name):
	import speech

	try:
		return speech.SpeechMode[str(name)].displayString
	except Exception:
		return str(name)


def available_speech_modes():
	"""Every speech mode NVDA offers, as [name, spoken label, value] triples.

	The order is NVDA's own enum order, which is the order its cycle uses. The value is the
	integer NVDA stores in speech.excludedSpeechModes, so the settings screen can mark the
	modes that are left out of the cycle.
	"""
	import speech

	out = []
	for mode in speech.SpeechMode:
		out.append([mode.name, mode.displayString, int(mode.value)])
	return out


def set_speech_mode(name):
	import speech

	try:
		mode = speech.SpeechMode[str(name)]
	except KeyError:
		return "unknown speech mode: " + str(name)
	speech.setSpeechMode(mode)
	_log("speech mode: " + mode.name)
	return "ok"


def cycle_speech_mode(forward=True):
	"""NVDA's NVDA+s: step through the speech modes and say which one is now active.

	Modes the user excluded are skipped, and NVDA requires at least two to be left in, so a
	single remaining mode never becomes a trap the user cannot cycle out of.
	"""
	import speech

	modes = list(speech.SpeechMode)
	# NVDA lets the user leave modes out of the cycle (speech.excludedSpeechModes, a list of
	# the enum values). It also requires at least two modes to remain, so a cycle can never
	# leave the reader stuck in one mode.
	try:
		import config

		excluded = set(int(value) for value in config.conf["speech"]["excludedSpeechModes"])
		kept = [mode for mode in modes if int(mode.value) not in excluded]
		if len(kept) >= 2:
			modes = kept
	except Exception:
		_log("speech modes: exclusions unreadable: " + traceback.format_exc())
	if len(modes) < 2:
		return speech_mode()
	current = speech.getState().speechMode
	if current not in modes:
		modes.append(current)
	index = modes.index(current)
	step = 1 if forward else -1
	for _ in range(len(modes)):
		index = (index + step) % len(modes)
		candidate = modes[index]
		if candidate == current:
			continue
		speech.setSpeechMode(candidate)
		return candidate.name
	return current.name
