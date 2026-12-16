"""Entry point for NVDA inside the Talking Eye app on Android."""

import json
import logging
import os
import sys
import threading
import traceback
import types

from java import jclass

SpeechBridge = jclass("org.talkingeye.nvda.SpeechBridge")
DiagnosticLog = jclass("org.talkingeye.nvda.DiagnosticLog")

APP_DIR = os.path.dirname(os.path.abspath(__file__))
LOCALE = "en"


def play_exit_sound():
	"""Play NVDA's shutdown chime when the service stops cleanly."""
	try:
		import config
		import nvwave

		if _booted and config.conf["general"]["playStartAndExitSounds"]:
			nvwave.playWaveFile(os.path.join(APP_DIR, "waves", "exit.wav"), asynchronous=False)
	except Exception:
		_log("play_exit_sound failed: " + traceback.format_exc())

lines = []
_nvda_status = "Not booted"
_booted = False
_boot_lock = threading.Lock()


def _install_win_bindings():
	"""NVDA calls into winBindings (Windows libraries), and none of it exists on Android.
	We install a stand-in: every Windows function returns zero, until we reach a part that needs a real implementation."""
	import importlib.abc
	import importlib.machinery

	if "winBindings.kernel32" in sys.modules:
		return

	class _Permissive(types.ModuleType):
		def __getattr__(self, name):
			if name.startswith("__"):
				raise AttributeError(name)
			fn = lambda *args, **kwargs: 0
			setattr(self, name, fn)
			return fn

	class _Finder(importlib.abc.MetaPathFinder, importlib.abc.Loader):
		def find_spec(self, fullname, path=None, target=None):
			if fullname == "winBindings" or fullname.startswith("winBindings."):
				return importlib.machinery.ModuleSpec(fullname, self, is_package=True)
			return None

		def create_module(self, spec):
			module = _Permissive(spec.name)
			module.__path__ = []
			return module

		def exec_module(self, module):
			pass

	pkg = types.ModuleType("winBindings")
	pkg.__path__ = []
	k32 = _Permissive("winBindings.kernel32")

	class SYSTEMTIME:
		def __init__(self):
			self.wYear = 0
			self.wMonth = 0
			self.wDayOfWeek = 0
			self.wDay = 0
			self.wHour = 0
			self.wMinute = 0
			self.wSecond = 0
			self.wMilliseconds = 0

	k32.SYSTEMTIME = SYSTEMTIME
	k32.SetThreadLocale = lambda lcid: 1
	pkg.kernel32 = k32
	sys.modules["winBindings"] = pkg
	sys.modules["winBindings.kernel32"] = k32
	if not any(isinstance(f, _Finder) for f in sys.meta_path):
		sys.meta_path.append(_Finder())


def _log(text):
	"""Write one line to the app's diagnostic log, and keep it for the on-screen report."""
	try:
		lines.append(text)
	except Exception:
		pass
	try:
		DiagnosticLog.add(str(text))
	except Exception:
		pass


class _AndroidLogHandler(logging.Handler):
	"""Forward NVDA's own log records to the app log, so nothing fails invisibly again."""

	# Only these modules' messages are written word for word: they are our own code talking about
	# itself. Anything else (NVDA core, add-ons) can quote what was on the screen, so only the
	# module, the level and the exception type are kept.
	VERBOSE_PREFIXES = ("reader", "addon_manager", "addon_store", "nvda_commands", "nvda_menu",
		"android_menu", "nvda_android", "speech_settings", "nvda_settings_layout")

	def emit(self, record):
		try:
			name = record.name or ""
			if name.split(".")[0] in self.VERBOSE_PREFIXES:
				_log(self.format(record))
			else:
				extra = ""
				if record.exc_info and record.exc_info[0] is not None:
					extra = " exc=" + record.exc_info[0].__name__
				_log("%s %s: (text withheld)%s" % (record.levelname, name, extra))
		except Exception:
			pass


def _install_log_bridge():
	try:
		import logHandler

		handler = _AndroidLogHandler()
		handler.setFormatter(logging.Formatter("%(levelname)s %(name)s: %(message)s"))
		logHandler.log.addHandler(handler)
		_sync_python_log_level(DiagnosticLog.getLevelKey())
		_log("log bridge installed")
	except Exception:
		_log("log bridge failed: " + traceback.format_exc())


def _writable_dir():
	"""A directory NVDA can write to: the app directory when possible, otherwise the Python directory."""
	base = None
	try:
		from com.chaquo.python import Python

		context = Python.getPlatform().getApplication()
		base = str(context.getFilesDir().getAbsolutePath())
	except Exception:
		base = APP_DIR
	path = os.path.join(base, "nvda")
	try:
		os.makedirs(path, exist_ok=True)
	except Exception:
		path = APP_DIR
	return path


def _boot():
	"""Start NVDA's layers in the right order."""
	global _booted, LOCALE
	_install_win_bindings()
	import nvda_android

	nvda_android.install()

	import globalVars

	globalVars.appDir = APP_DIR
	try:
		os.chdir(APP_DIR)
	except Exception:
		pass

	from NVDAState import WritePaths

	WritePaths.configDir = _writable_dir()

	import logHandler

	_install_log_bridge()
	logHandler.log.info("NVDA booting on Android")

	import languageHandler

	languageHandler.setLanguage(LOCALE)

	import queueHandler
	import core

	core.setPumpFunction(queueHandler.pumpAll)

	import config

	config.initialize()

	# English is the default language on first launch (matching standard NVDA Android UI),
	# while preserving user selection across restarts (including any of the bundled locales).
	try:
		langMarker = os.path.join(_writable_dir(), ".language-initialized")
		if not os.path.exists(langMarker):
			config.conf["general"]["language"] = "en"
			config.conf.save()
			with open(langMarker, "w", encoding="utf-8") as marker:
				marker.write("en\n")
		configured_lang = str(config.conf["general"]["language"] or "en").strip() or "en"
		languageHandler.setLanguage(configured_lang)
		LOCALE = languageHandler.getLanguage() or "en"
		try:
			SpeechBridge.setLanguage(LOCALE)
		except Exception:
			pass
	except Exception:
		logHandler.log.error("language init failed", exc_info=True)

	# NVDA only echoes characters in edit controls by default, and it decides that from the
	# focused object. On Android there is no NVDA object for the field yet, so that check fails
	# and typing stays silent. Echo is turned on for every field once, on first run; after
	# that the keyboard settings screen owns the value, so a user choice of Off, edit-controls
	# only or Always survives a restart. A failure here must never stop NVDA from booting.
	try:
		echoMarker = os.path.join(_writable_dir(), ".typing-echo-initialized")
		if not os.path.exists(echoMarker):
			config.conf["keyboard"]["speakTypedCharacters"] = 2
			config.conf["keyboard"]["speakTypedWords"] = 0
			config.conf.save()
			with open(echoMarker, "w", encoding="utf-8") as marker:
				marker.write("2\n")
	except Exception:
		logHandler.log.error("typing echo settings failed", exc_info=True)

	import characterProcessing

	characterProcessing.initialize()

	import speechDictHandler

	speechDictHandler.initialize()

	import synthDriverHandler

	synthDriverHandler.initialize()
	# The configured synthesizer wins; eSpeak NG is the default because it is the engine
	# that ships with the app. A synthesizer that fails to load falls back to eSpeak NG
	# and then to the Android engine, so a broken library never leaves the app silent.
	try:
		chosen = config.conf["speech"]["synth"]
	except Exception:
		chosen = "espeak"
	if chosen in (None, "", "auto"):
		chosen = "espeak"
	try:
		import importlib

		importlib.import_module("synthDrivers.espeak")
		_log("espeak driver import: ok")
	except Exception:
		_log("espeak driver import FAILED: " + traceback.format_exc())
	try:
		_log("synth list: " + repr(synthDriverHandler.getSynthList()))
	except Exception:
		_log("synth list FAILED: " + traceback.format_exc())
	_log("saved synth setting: " + repr(chosen))
	import speech

	active_name = None
	for candidate in (chosen, "espeak", "androidTts"):
		try:
			result = synthDriverHandler.setSynth(candidate)
			_log("setSynth(%s) returned %r" % (candidate, result))
			if result:
				active_name = getattr(synthDriverHandler.getSynth(), "name", None) or candidate
				break
		except Exception:
			_log("setSynth(%s) raised: %s" % (candidate, traceback.format_exc()))
	if active_name:
		try:
			config.conf["speech"]["synth"] = active_name
		except Exception:
			pass
	speech.initialize()
	if active_name:
		current_synth = synthDriverHandler.getSynth()
		if current_synth is None or getattr(current_synth, "name", None) != active_name:
			try:
				synthDriverHandler.setSynth(active_name)
			except Exception:
				_log("restore active synth failed: " + traceback.format_exc())
	try:
		active = synthDriverHandler.getSynth()
		_log("active synth: %r" % (active,))
	except Exception:
		_log("active synth unknown: " + traceback.format_exc())

	# Open the sink only after speech.initialize(): that call sets the synthesizer again, which
	# terminates the driver we just made and builds a fresh one. Opening before it wasted an
	# AudioTrack that was closed 14 ms later.
	try:
		import nvwave

		player = getattr(synthDriverHandler.getSynth(), "_player", None)
		if player is None:
			from synthDrivers import _espeak as _espeak_driver

			player = getattr(_espeak_driver, "player", None)
		if player is not None:
			player.open()
		_log("audio sink: " + str(nvwave.EspeakAudio.describe()))
	except Exception:
		_log("audio sink state failed: " + traceback.format_exc())

	# Add-ons load after the synthesizer is up, the way NVDA loads them at startup. This is what
	# makes an installed add-on's global plugins actually run.
	# The reader counts as booted from here on, because the synthesizer is up: an add-on that
	# announces itself while loading (ui.message) has to reach the speech layer, not the
	# pre-boot bridge.
	_booted = True
	try:
		import config
		import nvwave

		if config.conf["general"]["playStartAndExitSounds"]:
			played = nvwave.playWaveFile(os.path.join(APP_DIR, "waves", "start.wav"), asynchronous=True)
			_log("startup sound play=" + str(played))
	except Exception:
		_log("startup sound failed: " + traceback.format_exc())
	try:
		import globalPlugins
		import globalPluginHandler
		from addonHandler.packaging import addDirsToPythonPackagePath

		# NVDA's own mechanism: each running add-on's globalPlugins directory is added to the
		# package search path, then the plugins are imported. Without this an installed add-on
		# would sit in the list and never run.
		import addonHandler

		# The add-on directory has to be scanned before anything can be "running"; the manager
		# does this when it opens, but a fresh boot has not opened it.
		# isFirstLoad completes a pending install, which is what turns an installed add-on into a
		# running one; without it a fresh install stays pending and never loads.
		# Load persisted add-on enable/disable state before scanning so disabled add-ons stay disabled.
		try:
			addonHandler.state.load()
			addonHandler.disableAddonsIfAny()
		except Exception:
			_log("add-on state load failed: " + traceback.format_exc())
		list(addonHandler.getAvailableAddons(refresh=True, isFirstLoad=True))
		try:
			addonHandler.state.cleanupRemovedDisabledAddons()
			addonHandler.state.save()
		except Exception:
			pass
		# Say why each add-on is or is not running, so the condition is measured rather than guessed.
		try:
			for addon in addonHandler.getAvailableAddons():
				_log(
					"add-on %s: running=%r enabled=%r pendingInstall=%r pendingRemove=%r"
					% (
						addon.name,
						getattr(addon, "isRunning", "?"),
						getattr(addon, "isEnabled", "?"),
						getattr(addon, "isPendingInstall", "?"),
						getattr(addon, "isPendingRemove", "?"),
					),
				)
		except Exception:
			_log("add-on state read failed: " + traceback.format_exc())
		running = list(addonHandler.getRunningAddons())
		before = list(getattr(globalPlugins, "__path__", []))
		addDirsToPythonPackagePath(globalPlugins)
		after = list(getattr(globalPlugins, "__path__", []))
		_log(
			"add-ons running: %d, globalPlugins paths: %d -> %d"
			% (len(running), len(before), len(after)),
		)
		globalPluginHandler.initialize()
		_log("global plugins initialised")
		_collect_addon_errors()
	except Exception:
		_log("global plugins failed: " + traceback.format_exc())


def _report():
	"""One line on screen showing how far we got."""
	global _nvda_status
	parts = []
	try:
		with _boot_lock:
			if not _booted:
				_boot()
		import _l10n
		import languageHandler

		parts.append(_l10n.tr("NVDA log active: nvda", "لوج NVDA شغال: nvda"))
		parts.append(_l10n.tr("Language: ", "الترجمة: ") + str(languageHandler.getLanguage()))
		import synthDriverHandler

		synth = synthDriverHandler.getSynth()
		none_label = _l10n.tr("none", "مفيش")
		parts.append(_l10n.tr("Synth: ", "المحرك: ") + (synth.name if synth else none_label))
		parts.append(_l10n.tr("Speech: ", "الكلام: ") + _("Speech"))
	except Exception:
		import _l10n

		parts.append(_l10n.tr("Failed: ", "فشل: ") + traceback.format_exc().splitlines()[-1])
	_nvda_status = " | ".join(parts)
	return _nvda_status


def start():
	"""Boot the reader. It stays silent on purpose: a reader that talks about itself
	before the user has touched anything is noise, not information."""
	return _report()


def on_speech_done(utteranceId=None):
	"""Called from Kotlin when the Android engine finishes an utterance.

	NVDA's speech manager only moves on to the next utterance when the driver
	says it is done, so this keeps the queue flowing. The utterance id stops a
	late stop callback from an older utterance releasing the new one's indexes."""
	if not _booted:
		return
	try:
		import synthDriverHandler

		synth = synthDriverHandler.getSynth()
		hook = getattr(synth, "onUtteranceDone", None)
		if hook is not None:
			hook(utteranceId)
	except Exception:
		_log("on_speech_done failed: " + traceback.format_exc())


_delayed_char_lock = threading.RLock()
_delayed_char_timer = None
_delayed_char_token = 0


def _cancel_delayed_char_desc():
	global _delayed_char_timer, _delayed_char_token
	with _delayed_char_lock:
		_delayed_char_token += 1
		timer = _delayed_char_timer
		_delayed_char_timer = None
	if timer is not None:
		try:
			timer.cancel()
		except Exception:
			pass


def _speak_delayed_char_description(token, ch):
	with _delayed_char_lock:
		if token != _delayed_char_token:
			return
	if not _booted:
		return
	try:
		import config
		import languageHandler
		import speech
		import speech.speech as _speech_impl

		if not bool(config.conf["speech"]["delayedCharacterDescriptions"]):
			return
		lang = languageHandler.getLanguage() or "en"
		seq = list(_speech_impl.getSingleCharDescription(ch, locale=lang))
		if not seq:
			return
		with _delayed_char_lock:
			if token != _delayed_char_token:
				return
		with speech.allowOnDemandSpeech():
			speech.speak(seq)
	except Exception:
		_log("delayedCharDesc failed: " + traceback.format_exc())


def speak_character(text, interrupt=True):
	"""Speak a single character (or short unit) during cursor/granularity navigation and
	optionally schedule NVDA's delayed character description."""
	global _delayed_char_timer, _delayed_char_token
	_cancel_delayed_char_desc()
	s = str(text or "")
	if not s:
		return
	if not _booted:
		SpeechBridge.speak(s)
		return
	try:
		import unicodedata
		import config
		import languageHandler
		import speech
		import speech.speech as _speech_impl

		if interrupt:
			speech.cancelSpeech()
		lang = languageHandler.getLanguage() or "en"
		norm_mode = _feature_flag_name(config.conf["speech"]["unicodeNormalization"])
		report_norm = bool(config.conf["speech"]["reportNormalizedForCharacterNavigation"])
		spoken_text = s
		was_normalized = False
		if norm_mode == "enabled":
			nfkc = unicodedata.normalize("NFKC", s)
			if nfkc != s:
				was_normalized = True
				spoken_text = nfkc
		with speech.allowOnDemandSpeech():
			_speech_impl.speakSpelling(spoken_text, locale=lang, useCharacterDescriptions=False)
			if was_normalized and report_norm:
				speech.speakMessage(_("Normalized"))
		if (
			len(spoken_text) == 1
			and bool(config.conf["speech"]["delayedCharacterDescriptions"])
		):
			with _delayed_char_lock:
				_delayed_char_token += 1
				tok = _delayed_char_token
				timer = threading.Timer(1.0, _speak_delayed_char_description, args=(tok, spoken_text))
				timer.daemon = True
				_delayed_char_timer = timer
				timer.start()
	except Exception:
		_log("speak_character failed: " + traceback.format_exc())
		SpeechBridge.speak(s)


def on_focus(text, on_demand=False, interrupt=True):
	global lines, _say_all_stop
	try:
		_cancel_delayed_char_desc()
		# Anything new being announced ends a say all, the way NVDA stops reading when the reader
		# moves or touches something else. Without this the loop kept speaking over the new focus.
		_say_all_stop = True
		lines.append(text)
		if len(lines) > 50:
			del lines[:-50]
		if _booted:
			import speech

			# NVDA's own touch exploration (screenExplorer.ScreenExplorer.moveTo) cancels
			# speech before announcing a newly touched object, so the announcement follows
			# the finger instead of queueing behind everything touched before it.
			if on_demand:
				with speech.allowOnDemandSpeech():
					if interrupt:
						speech.cancelSpeech()
					speech.speakMessage(text)
			else:
				if interrupt:
					speech.cancelSpeech()
				speech.speakMessage(text)
		else:
			SpeechBridge.speak(text)
	except Exception:
		_log("on_focus failed: " + traceback.format_exc())


def echo_characters():
	"""Fast read of NVDA's typing echo setting for onSelectionChanged without full JSON serialization."""
	if not _booted:
		return True
	try:
		import config

		return bool(config.conf["keyboard"]["speakTypedCharacters"])
	except Exception:
		return True


def on_typed(text, editable=True, protected_field=False, password_style="star"):
	"""Text typed into an Android field, handed to NVDA's own typing echo.

	Binds editability and protection flags around NVDA's speakTypedCharacters so Off,
	Edit-controls-only, and Always behave accurately without ever logging typed content.
	"""
	try:
		if not text:
			return
		_cancel_delayed_char_desc()
		style = str(password_style or "star").strip().lower()
		is_protected = bool(protected_field)
		if is_protected and style == "none":
			return
		if not _booted:
			if is_protected:
				ch = "\u2022" if style == "bullet" else "*"
				for c in str(text):
					if c != "\b":
						SpeechBridge.speak(ch)
			else:
				SpeechBridge.speak(str(text))
			return
		import api
		import config
		import speech
		import speech.speech as _speech_impl

		if bool(config.conf["keyboard"]["speechInterruptForCharacters"]):
			speech.cancelSpeech()

		orig_editable = _speech_impl.isFocusEditable
		orig_protected = api.isTypingProtected
		orig_char = _speech_impl.PROTECTED_CHAR
		_speech_impl.isFocusEditable = lambda: bool(editable)
		api.isTypingProtected = lambda: is_protected
		if is_protected:
			_speech_impl.PROTECTED_CHAR = "\u2022" if style == "bullet" else "*"
		try:
			for ch in str(text):
				_speech_impl.speakTypedCharacters(ch)
		finally:
			_speech_impl.isFocusEditable = orig_editable
			api.isTypingProtected = orig_protected
			_speech_impl.PROTECTED_CHAR = orig_char
	except Exception:
		_log("on_typed failed: " + traceback.format_exc())


def _feature_flag_name(raw):
	"""A feature flag as the lowercase name NVDA stores it under.

	A flag can arrive as the FeatureFlag NVDA's config returns, as the enum member itself,
	or as the plain string an older config file carried; all three end up as "default",
	"enabled", "disabled", "sentence", "paragraph" or "line".
	"""
	inner = getattr(raw, "value", raw)
	name = getattr(inner, "name", None) or getattr(raw, "name", None)
	if name:
		return str(name).strip().lower()
	return str(raw).strip().lower()


def _int_list(value):
	"""A list of whole numbers from Kotlin: an int array, a JSON array or a plain sequence."""
	if isinstance(value, str):
		value = json.loads(value)
	length = getattr(value, "length", None)
	if callable(length):
		return [int(value.get(index)) for index in range(int(length()))]
	return [int(item) for item in value]


_synth_options_cache = {}


def _android_tts_options():
	voices = []
	variants = []
	try:
		voices = json.loads(str(SpeechBridge.getVoicesJson() or "[]"))
	except Exception:
		voices = [["default", "Default"]]
	try:
		variants = json.loads(str(SpeechBridge.getEnginesJson() or "[]"))
	except Exception:
		variants = [["default", "Default"]]
	return {
		"voices": voices,
		"variants": variants,
	}


def _cache_synth_options(synth):
	if synth is None:
		return
	name = getattr(synth, "name", "")
	if not name:
		return
	if name == "androidTts":
		_synth_options_cache[name] = _android_tts_options()
		return
	voices = []
	try:
		for identifier, info in synth.availableVoices.items():
			voices.append([identifier, info.displayName])
	except Exception:
		pass
	variants = []
	try:
		if synth.isSupported("variant"):
			for identifier, info in synth.availableVariants.items():
				variants.append([identifier, info.displayName])
	except Exception:
		pass
	_synth_options_cache[name] = {
		"voices": voices,
		"variants": variants,
	}


def synth_options(synth_name):
	"""Return cached [voices, variants] for a synthesizer without interrupting active audio."""
	name = str(synth_name or "")
	if name == "androidTts":
		return json.dumps(_android_tts_options())
	try:
		import synthDriverHandler

		active = synthDriverHandler.getSynth()
		if active is not None:
			_cache_synth_options(active)
	except Exception:
		pass
	return json.dumps(_synth_options_cache.get(name, {"voices": [], "variants": []}))


def get_settings():
	"""The settings the app screen shows, read from NVDA's own config.

	Nothing is kept on the Kotlin side: NVDA stays the single place a setting lives,
	so a value changed here is the same value NVDA uses when it speaks."""
	import json

	values = {
		"rate": 50,
		"pitch": 50,
		"volume": 100,
		"symbolLevel": 0,
		"echoChars": True,
		"echoWords": False,
		"sayCap": False,
		"beepCaps": False,
		"trustVoiceLanguage": True,
		"unicodeNormalization": "default",
		"sayAllReadingUnit": "default",
		"reportNormalizedForCharacterNavigation": True,
		"excludedSpeechModes": [],
		"keyboardLayout": "desktop",
		"speakTypedCharacters": 1,
		"speakTypedWords": 0,
		"speakCommandKeys": False,
		"speechInterruptForCharacters": True,
		"speechInterruptForEnter": True,
		"allowSkimReadingInSayAll": False,
		"beepForLowercaseWithCapslock": True,
		"alertForSpellingErrors": True,
		"handleInjectedKeys": True,
		"multiPressTimeout": 500,
		"language": "en",
		"effectiveLanguage": "en",
		"availableLanguages": [["Windows", "System default"], ["en", "English"], ["ar", "Arabic"]],
		"saveConfigurationOnExit": True,
		"playStartAndExitSounds": True,
		"touchLayout": "talkback",
		"touchMode": "object",
		"swipeDirectionMode": "system",
		"readStatusBar": True,
		"speakControlTypes": True,
		"speakPositions": True,
		"speakScrollProgress": True,
		"scrollAnnounceMode": "focused",
		"twoFingerDragScroll": True,
		"scrollStepMode": "stage",
		"announceDynamicChanges": True,
		"singleTapNavBar": False,
		"keyboardTypingMode": "lift_ime",
		"passwordEchoStyle": "star",
		"ocrLanguage": "auto",
		"screenCurtain": False,
		"notificationSpeechMode": "unlocked_only",
		"speakNotificationSource": True,
		"announceTimeOnScreenWake": "locked_only",
		"announceBatteryOnScreenWake": "charging_only",
		"diagnosticLogLevel": DiagnosticLog.getLevelKey(),
		"booted": _booted,
	}
	try:
		values["diagnosticLogLevel"] = str(DiagnosticLog.getLevelKey())
	except Exception:
		pass
	try:
		GesturePrefs = jclass("org.talkingeye.nvda.GesturePrefs")
		values["touchLayout"] = str(GesturePrefs.getTouchLayout())
		values["touchMode"] = str(GesturePrefs.getTouchMode())
		values["swipeDirectionMode"] = str(GesturePrefs.getSwipeDirectionMode())
		values["readStatusBar"] = bool(GesturePrefs.getReadStatusBar())
		values["speakControlTypes"] = bool(GesturePrefs.getSpeakControlTypes())
		values["speakPositions"] = bool(GesturePrefs.getSpeakPositions())
		values["speakScrollProgress"] = bool(GesturePrefs.getSpeakScrollProgress())
		values["scrollAnnounceMode"] = str(GesturePrefs.getScrollAnnounceMode())
		values["twoFingerDragScroll"] = bool(GesturePrefs.getTwoFingerDragScroll())
		values["scrollStepMode"] = str(GesturePrefs.getScrollStepMode())
		values["announceDynamicChanges"] = bool(GesturePrefs.getAnnounceDynamicChanges())
		values["singleTapNavBar"] = bool(GesturePrefs.getSingleTapNavBar())
		values["keyboardTypingMode"] = str(GesturePrefs.getKeyboardTypingMode())
		values["passwordEchoStyle"] = str(GesturePrefs.getPasswordEchoStyle())
		values["ocrLanguage"] = str(GesturePrefs.getOcrLanguage())
		values["screenCurtain"] = bool(GesturePrefs.getScreenCurtain())
		values["notificationSpeechMode"] = str(GesturePrefs.getNotificationSpeechMode())
		values["speakNotificationSource"] = bool(GesturePrefs.getSpeakNotificationSource())
		values["announceTimeOnScreenWake"] = str(GesturePrefs.getAnnounceTimeOnScreenWake())
		values["announceBatteryOnScreenWake"] = str(GesturePrefs.getAnnounceBatteryOnScreenWake())
	except Exception:
		pass
	if not _booted:
		return json.dumps(values)
	try:
		import config
		import languageHandler

		general = config.conf["general"]
		values["language"] = str(general["language"] or "en")
		values["effectiveLanguage"] = str(languageHandler.getLanguage() or "en")
		values["availableLanguages"] = [
			[str(code), str(desc or code)]
			for code, desc in languageHandler.getAvailableLanguages(presentational=True)
		]
		values["saveConfigurationOnExit"] = bool(general["saveConfigurationOnExit"])
		values["playStartAndExitSounds"] = bool(general["playStartAndExitSounds"])
	except Exception:
		lines.append("ERROR: " + traceback.format_exc())
	try:
		import config

		# NVDA stores the symbol level as 0, 100, 200 or 300. The screen uses a position 0 to 3.
		values["symbolLevel"] = int(config.conf["speech"]["symbolLevel"]) // 100
		values["echoChars"] = bool(config.conf["keyboard"]["speakTypedCharacters"])
		values["echoWords"] = bool(config.conf["keyboard"]["speakTypedWords"])
	except Exception:
		lines.append("ERROR: " + traceback.format_exc())
	if not _booted:
		return json.dumps(values)
	try:
		import config

		# The keyboard panel reads NVDA's own keyboard settings. The two echo settings are
		# integers 0 to 2 (off, only in edit controls, always); echoChars and echoWords above
		# stay booleans for the older screen that still uses them.
		keyboard = config.conf["keyboard"]
		values["keyboardLayout"] = str(keyboard["keyboardLayout"]).strip().lower()
		values["speakTypedCharacters"] = int(keyboard["speakTypedCharacters"])
		values["speakTypedWords"] = int(keyboard["speakTypedWords"])
		values["speakCommandKeys"] = bool(keyboard["speakCommandKeys"])
		values["speechInterruptForCharacters"] = bool(keyboard["speechInterruptForCharacters"])
		values["speechInterruptForEnter"] = bool(keyboard["speechInterruptForEnter"])
		values["allowSkimReadingInSayAll"] = bool(keyboard["allowSkimReadingInSayAll"])
		values["beepForLowercaseWithCapslock"] = bool(keyboard["beepForLowercaseWithCapslock"])
		values["alertForSpellingErrors"] = bool(keyboard["alertForSpellingErrors"])
		values["handleInjectedKeys"] = bool(keyboard["handleInjectedKeys"])
		values["multiPressTimeout"] = int(keyboard["multiPressTimeout"])
	except Exception:
		lines.append("ERROR: " + traceback.format_exc())
	try:
		import synthDriverHandler

		synth = synthDriverHandler.getSynth()
		if synth is not None:
			values["rate"] = int(synth.rate)
			values["pitch"] = int(synth.pitch)
			values["volume"] = int(synth.volume)
			values["synth"] = synth.name
			values["synthName"] = synth.description
			values["voice"] = getattr(synth, "voice", "")
			voices = []
			try:
				for identifier, info in synth.availableVoices.items():
					voices.append([identifier, info.displayName])
			except Exception:
				pass
			values["voices"] = voices
			_cache_synth_options(synth)
			synths = []
			try:
				for name, description in synthDriverHandler.getSynthList():
					synths.append([name, description])
			except Exception:
				pass
			values["synths"] = synths
	except Exception:
		lines.append("ERROR: " + traceback.format_exc())
	if not _booted:
		return json.dumps(values)
	try:
		import config

		values["autoLanguage"] = bool(config.conf["speech"]["autoLanguageSwitching"])
		values["autoDialect"] = bool(config.conf["speech"]["autoDialectSwitching"])
	except Exception:
		lines.append("ERROR: " + traceback.format_exc())
	if not _booted:
		return json.dumps(values)
	try:
		import config

		# The four speech settings that are a plain config value or a feature flag, and the
		# speech modes the cycle leaves out. A flag keeps NVDA's own lowercase name, so
		# "default" is not silently shown as the behaviour the default happens to mean.
		values["trustVoiceLanguage"] = bool(config.conf["speech"]["trustVoiceLanguage"])
		values["unicodeNormalization"] = _feature_flag_name(
			config.conf["speech"]["unicodeNormalization"],
		)
		values["sayAllReadingUnit"] = _feature_flag_name(config.conf["speech"]["sayAllReadingUnit"])
		values["reportNormalizedForCharacterNavigation"] = bool(
			config.conf["speech"]["reportNormalizedForCharacterNavigation"],
		)
		values["excludedSpeechModes"] = [
			int(mode) for mode in config.conf["speech"]["excludedSpeechModes"]
		]
	except Exception:
		lines.append("ERROR: " + traceback.format_exc())
	try:
		import speech_settings

		values.update(speech_settings.describe())
	except Exception:
		lines.append("ERROR: " + traceback.format_exc())
	return json.dumps(values)


def _sync_python_log_level(level_key):
	"""Align Android DiagnosticLog level and NVDA's Python logger threshold cleanly."""
	key = str(level_key).strip().lower()
	try:
		import logHandler

		if key == "detailed":
			logHandler.log.setLevel(logging.DEBUG)
		elif key == "info":
			logHandler.log.setLevel(logging.INFO)
		else:
			logHandler.log.setLevel(logging.WARNING)
	except Exception:
		pass
	return key


def set_setting(name, value):
	"""Change one setting in NVDA's config and save it, so it survives a restart."""
	if name == "diagnosticLogLevel":
		choice = str(value).strip().lower()
		if choice not in ("minimal", "info", "detailed"):
			return "unknown diagnostic log level: " + choice
		try:
			DiagnosticLog.setLevel(choice)
			_sync_python_log_level(choice)
			if _booted:
				import config

				nvda_level = "DEBUG" if choice == "detailed" else ("INFO" if choice == "info" else "WARNING")
				config.conf["general"]["loggingLevel"] = nvda_level
				config.conf.save()
		except Exception:
			_log("set_setting(diagnosticLogLevel) failed: " + traceback.format_exc())
			return "ERROR: " + traceback.format_exc()
		return "ok"
	if name == "touchLayout":
		choice = str(value).strip().lower()
		if choice not in ("talkback", "nvda"):
			return "unknown touch layout: " + choice
		try:
			jclass("org.talkingeye.nvda.GesturePrefs").setTouchLayout(choice)
			jclass("org.talkingeye.nvda.ReaderService").notifyServiceFlagsChanged()
		except Exception:
			_log("set_setting(touchLayout) failed: " + traceback.format_exc())
			return "ERROR: " + traceback.format_exc()
		return "ok"
	if name == "touchMode":
		choice = str(value).strip().lower()
		if choice not in ("object", "text"):
			return "unknown touch mode: " + choice
		try:
			jclass("org.talkingeye.nvda.GesturePrefs").setTouchMode(choice)
		except Exception:
			_log("set_setting(touchMode) failed: " + traceback.format_exc())
			return "ERROR: " + traceback.format_exc()
		return "ok"
	if name in ("notificationSpeechMode", "announceTimeOnScreenWake", "announceBatteryOnScreenWake"):
		choice = str(value).strip().lower()
		try:
			prefs = jclass("org.talkingeye.nvda.GesturePrefs")
			if name == "notificationSpeechMode":
				if choice not in ("off", "unlocked_only", "always"):
					return "unknown notificationSpeechMode: " + choice
				prefs.setNotificationSpeechMode(choice)
			elif name == "announceTimeOnScreenWake":
				if choice not in ("off", "locked_only", "always"):
					return "unknown announceTimeOnScreenWake: " + choice
				prefs.setAnnounceTimeOnScreenWake(choice)
			else:
				if choice not in ("off", "charging_only", "always"):
					return "unknown announceBatteryOnScreenWake: " + choice
				prefs.setAnnounceBatteryOnScreenWake(choice)
		except Exception:
			_log(f"set_setting({name}) failed: " + traceback.format_exc())
			return "ERROR: " + traceback.format_exc()
		return "ok"
	if name == "ocrLanguage":
		choice = str(value).strip() or "auto"
		try:
			jclass("org.talkingeye.nvda.GesturePrefs").setOcrLanguage(choice)
		except Exception:
			_log("set_setting(ocrLanguage) failed: " + traceback.format_exc())
			return "ERROR: " + traceback.format_exc()
		return "ok"
	if name in ("scrollStepMode", "scrollAnnounceMode", "keyboardTypingMode", "passwordEchoStyle", "swipeDirectionMode"):
		choice = str(value).strip().lower()
		try:
			prefs = jclass("org.talkingeye.nvda.GesturePrefs")
			if name == "scrollStepMode":
				if choice not in ("stage", "page"):
					return "unknown scrollStepMode: " + choice
				prefs.setScrollStepMode(choice)
			elif name == "scrollAnnounceMode":
				if choice not in ("focused", "range", "both", "none"):
					return "unknown scrollAnnounceMode: " + choice
				prefs.setScrollAnnounceMode(choice)
			elif name == "keyboardTypingMode":
				if choice not in ("lift_ime", "lift_ime_all", "double_tap"):
					return "unknown keyboardTypingMode: " + choice
				prefs.setKeyboardTypingMode(choice)
			elif name == "swipeDirectionMode":
				if choice not in ("system", "ltr", "rtl"):
					return "unknown swipeDirectionMode: " + choice
				prefs.setSwipeDirectionMode(choice)
			else:
				if choice not in ("star", "bullet", "none"):
					return "unknown passwordEchoStyle: " + choice
				prefs.setPasswordEchoStyle(choice)
		except Exception:
			_log(f"set_setting({name}) failed: " + traceback.format_exc())
			return "ERROR: " + traceback.format_exc()
		return "ok"
	if name in (
		"readStatusBar",
		"speakControlTypes",
		"speakPositions",
		"speakScrollProgress",
		"twoFingerDragScroll",
		"announceDynamicChanges",
		"singleTapNavBar",
		"screenCurtain",
		"speakNotificationSource",
	):
		setter_names = {
			"readStatusBar": "setReadStatusBar",
			"speakControlTypes": "setSpeakControlTypes",
			"speakPositions": "setSpeakPositions",
			"speakScrollProgress": "setSpeakScrollProgress",
			"twoFingerDragScroll": "setTwoFingerDragScroll",
			"announceDynamicChanges": "setAnnounceDynamicChanges",
			"singleTapNavBar": "setSingleTapNavBar",
			"screenCurtain": "setScreenCurtain",
			"speakNotificationSource": "setSpeakNotificationSource",
		}
		try:
			prefs = jclass("org.talkingeye.nvda.GesturePrefs")
			getattr(prefs, setter_names[name])(bool(value))
			if name == "screenCurtain":
				jclass("org.talkingeye.nvda.ReaderService").notifyScreenCurtainChanged()
			elif name == "twoFingerDragScroll":
				jclass("org.talkingeye.nvda.ReaderService").notifyServiceFlagsChanged()
		except Exception:
			_log(f"set_setting({name}) failed: " + traceback.format_exc())
			return "ERROR: " + traceback.format_exc()
		return "ok"
	if not _booted:
		return "not booted"
	try:
		import config

		if name == "rate":
			import synthDriverHandler

			synth = synthDriverHandler.getSynth()
			if synth is None:
				return "no synth"
			synth.rate = int(value)
		elif name == "symbolLevel":
			config.conf["speech"]["symbolLevel"] = int(value) * 100
		elif name == "echoChars":
			# Use 2 (ALWAYS) for True because api.getFocusObject() is None on Android.
			config.conf["keyboard"]["speakTypedCharacters"] = 2 if bool(value) else 0
		elif name == "echoWords":
			config.conf["keyboard"]["speakTypedWords"] = 2 if bool(value) else 0
		elif name == "keyboardLayout":
			layout = str(value).strip().lower()
			if layout not in ("desktop", "laptop"):
				return "unknown keyboard layout: " + layout
			config.conf["keyboard"]["keyboardLayout"] = layout
		elif name in ("speakTypedCharacters", "speakTypedWords"):
			try:
				level = int(value)
			except Exception:
				return "bad typing echo value: " + repr(value)
			if level not in (0, 1, 2):
				return "typing echo must be 0, 1 or 2: " + repr(value)
			config.conf["keyboard"][name] = level
		elif name in (
			"speakCommandKeys",
			"speechInterruptForCharacters",
			"speechInterruptForEnter",
			"allowSkimReadingInSayAll",
			"beepForLowercaseWithCapslock",
			"alertForSpellingErrors",
			"handleInjectedKeys",
		):
			config.conf["keyboard"][name] = bool(value)
		elif name == "multiPressTimeout":
			try:
				timeout = int(value)
			except Exception:
				return "bad multiple key press timeout: " + repr(value)
			if timeout < 100 or timeout > 20000:
				return "multiple key press timeout must be 100..20000: " + repr(value)
			config.conf["keyboard"]["multiPressTimeout"] = timeout
		elif name == "autoLanguage":
			config.conf["speech"]["autoLanguageSwitching"] = bool(value)
		elif name == "autoDialect":
			config.conf["speech"]["autoDialectSwitching"] = bool(value)
		elif name == "trustVoiceLanguage":
			config.conf["speech"]["trustVoiceLanguage"] = bool(value)
		elif name == "unicodeNormalization":
			choice = str(value).strip().lower()
			if choice not in ("default", "enabled", "disabled"):
				return "unknown unicode normalization option: " + choice
			config.conf["speech"]["unicodeNormalization"] = choice
		elif name == "sayAllReadingUnit":
			unit = str(value).strip().lower()
			if unit not in ("default", "sentence", "paragraph", "line"):
				return "unknown say all reading unit: " + unit
			config.conf["speech"]["sayAllReadingUnit"] = unit
		elif name == "reportNormalizedForCharacterNavigation":
			config.conf["speech"]["reportNormalizedForCharacterNavigation"] = bool(value)
		elif name == "excludedSpeechModes":
			import speech

			all_modes = [int(mode.value) for mode in speech.SpeechMode]
			try:
				excluded = sorted({int(item) for item in _int_list(value)})
			except Exception:
				return "bad speech mode list: " + repr(value)
			unknown = [mode for mode in excluded if mode not in all_modes]
			if unknown:
				return "unknown speech modes: " + repr(unknown)
			# NVDA keeps at least two modes in the cycle, so a cycle can never leave the
			# reader stuck in one mode with no way back.
			if len(all_modes) - len(excluded) < 2:
				return "at least 2 speech modes must stay"
			config.conf["speech"]["excludedSpeechModes"] = excluded
		elif name == "language":
			import languageHandler

			choice = str(value).strip()
			if choice.lower() == "system":
				choice = "Windows"
			available = set(languageHandler.listNVDALocales())
			if choice not in available:
				return "unknown language: " + choice
			global LOCALE
			config.conf["general"]["language"] = choice
			languageHandler.setLanguage(choice)
			LOCALE = languageHandler.getLanguage() or "en"
			try:
				SpeechBridge.setLanguage(choice)
			except Exception:
				pass
		elif name in ("saveConfigurationOnExit", "playStartAndExitSounds"):
			config.conf["general"][name] = bool(value)
		elif name == "synth":
			import synthDriverHandler

			if not synthDriverHandler.setSynth(str(value)):
				return "could not load " + str(value)
		elif name in ("pitch", "volume", "voice"):
			import synthDriverHandler

			synth = synthDriverHandler.getSynth()
			if synth is None:
				return "no synth"
			if name == "voice":
				synth.voice = str(value)
			else:
				setattr(synth, name, int(value))
		elif name in (
			"variant",
			"rateBoost",
			"inflection",
			"spelling",
			"capPitch",
			"sayCap",
			"beepCaps",
			"dictionaryEnabled",
			"reportLanguage",
			"reportNotSupportedLanguage",
			"delayedCharacterDescriptions",
			"speechMode",
			"cldrData",
			"modernRegex",
		):
			import speech_settings

			result = speech_settings.set_value(name, value)
			if result != "ok":
				return result
		else:
			return "unknown setting: " + str(name)
		config.conf.save()
		_log("set_setting(%s=%r) ok" % (name, value))
		return "ok"
	except Exception:
		_log("set_setting(%s=%r) failed: %s" % (name, value, traceback.format_exc()))
		return "ERROR: " + traceback.format_exc()


def cycle_speech_mode(forward=True):
	"""NVDA's own speech-mode cycle, for the settings ring and the cycle command."""
	import speech_settings

	return speech_settings.cycle_speech_mode(bool(forward))


def get_dictionary(kind):
	"""Every entry of one speech dictionary, for the dictionary screen."""
	import speech_settings

	return speech_settings.dictionary(kind)


def save_dictionary_entry(kind, index, entry):
	import speech_settings

	return speech_settings.save_dictionary_entry(kind, index, entry)


def delete_dictionary_entry(kind, index):
	import speech_settings

	return speech_settings.delete_dictionary_entry(kind, index)


def set_dictionary_enabled(kind, enabled):
	"""Turn one speech dictionary on or off, the way NVDA's checkbox does."""
	import speech_settings

	return speech_settings.set_value("dictionaryEnabled", [kind, bool(enabled)])


def get_dictionary_types():
	import speech_settings

	return json.dumps(speech_settings.dictionary_types())


def search_symbols(query):
	import speech_settings

	return speech_settings.search_symbols(query)


def save_symbol(identifier, replacement, level):
	import speech_settings

	return speech_settings.save_symbol(identifier, replacement, level)


def delete_symbol(identifier):
	import speech_settings

	return speech_settings.delete_symbol(identifier)


def get_symbol_levels():
	import speech_settings

	return json.dumps(speech_settings.symbol_levels())


_paused = False


def toggle_pause():
	"""Pause or resume NVDA's speech, for the gesture that does it. Returns "paused" or "resumed"."""
	global _paused
	_paused = not _paused
	try:
		import speech

		speech.pauseSpeech(_paused)
	except Exception:
		_log("toggle_pause failed: " + traceback.format_exc())
	return "paused" if _paused else "resumed"


def run_command(identifier):
	"""Run one of NVDA's commands, as a gesture asked for it."""
	import nvda_commands

	return nvda_commands.run_command(identifier)


def get_commands():
	"""The commands a gesture can be assigned to, with NVDA's names."""
	import nvda_commands

	return nvda_commands.describe()


def get_menu():
	"""NVDA's menu, as a flat list the screen draws in order."""
	import nvda_menu

	return nvda_menu.menu()


def get_about():
	import nvda_menu

	return nvda_menu.about()


def get_addons():
	import addon_manager

	return addon_manager.list_addons()


def install_addon(path):
	import addon_manager

	return addon_manager.install(path)


def set_addon_enabled(name, enabled):
	import addon_manager

	return addon_manager.set_enabled(name, enabled)


def remove_addon(name):
	import addon_manager

	return addon_manager.remove(name)


def get_addon_restart_note():
	import addon_manager

	return addon_manager.restart_note()


_say_all_stop = False
_say_all_position = 0


def cancel_speech():
	"""Stop speaking through NVDA's own cancel, so its queue and the audio sink stay in step."""
	global _say_all_stop
	_say_all_stop = True
	try:
		import speech

		speech.cancelSpeech()
		return "ok"
	except Exception:
		_log("cancel_speech failed: " + traceback.format_exc())
		return "ERROR: " + traceback.format_exc()


def read_manifest(path):
	"""Delegate manifest reading to addon_store so callers on reader or addon_store both work."""
	import addon_store

	return addon_store.read_manifest(path)


def _sink_idle():
	"""True when the active speech sink has finished playing its current utterance."""
	try:
		import synthDriverHandler

		synth = synthDriverHandler.getSynth()
		is_idle = getattr(synth, "is_idle", None)
		if callable(is_idle):
			return bool(is_idle())
	except Exception:
		pass
	try:
		import nvwave

		described = nvwave.EspeakAudio.describe()
	except Exception:
		return True
	if not isinstance(described, str) or "frames=" not in described:
		return True
	try:
		import synthDriverHandler

		synth = synthDriverHandler.getSynth()
		if synth is not None and getattr(synth, "name", "") == "androidTts":
			return bool(synth.is_idle())
		return bool(nvwave.EspeakAudio.idle())
	except Exception:
		return True


def _split_say_all_pieces(pieces):
	"""Honor speech.sayAllReadingUnit when splitting long blocks into readable chunks."""
	unit = "default"
	try:
		import config

		unit = _feature_flag_name(config.conf["speech"]["sayAllReadingUnit"])
	except Exception:
		unit = "default"
	out = []
	for raw in pieces:
		text = str(raw).strip()
		if not text:
			continue
		if unit == "line":
			parts = [p.strip() for p in text.splitlines() if p.strip()]
			out.extend(parts if parts else [text])
		elif unit == "sentence":
			import re

			parts = [p.strip() for p in re.split(r"(?<=[.!?؟])\s+", text) if p.strip()]
			out.extend(parts if parts else [text])
		else:
			out.append(text)
	return out


def say_all(items):
	"""NVDA's say all: read a list of text pieces in order, one after another.

	The caller (the accessibility service) decides what the content is and where reading starts;
	this loop is the part NVDA owns: speak the piece, wait for it to be heard, move on, and stop
	the moment the user interrupts. Returns a short account of how far it got.
	"""
	global _say_all_stop, _say_all_position
	import time

	try:
		pieces = items if isinstance(items, (list, tuple)) else json.loads(items)
	except Exception:
		import _l10n

		_log("say_all: unreadable list: " + traceback.format_exc())
		return _l10n.tr("Invalid reading list", "قائمة القراءة غير صالحة")
	texts = _split_say_all_pieces(pieces)
	if not texts:
		import _l10n

		return _l10n.tr("Nothing to read", "لا يوجد ما يُقرأ")
	if not _booted:
		import _l10n

		return _l10n.tr("Screen reader has not booted yet", "قارئ الشاشة لم يُقلع بعد")

	_say_all_stop = False
	_say_all_position = 0
	spoken = 0
	try:
		import speech

		with speech.allowOnDemandSpeech():
			for text in texts:
				if _say_all_stop:
					break
				speech.speakMessage(text)
				spoken += 1
				_say_all_position = spoken
				deadline = time.time() + 30
				while not _sink_idle():
					if _say_all_stop:
						break
					if time.time() > deadline:
						_log("say_all: sink did not drain, moving on")
						break
					time.sleep(0.04)
	finally:
		_log("say all: read %d of %d" % (spoken, len(texts)))
	return "read %d of %d" % (spoken, len(texts))


def stop_say_all():
	"""Stop a running say all without touching anything else."""
	global _say_all_stop
	_say_all_stop = True
	return "ok"


def say_all_state():
	"""How far say all has got, for the caller that started it."""
	return json.dumps({"position": _say_all_position, "stopped": _say_all_stop})


_addon_errors = []


def _collect_addon_errors():
	"""Find the add-ons whose plugins did not import, so the manager can say so.

	NVDA reports a broken global plugin and carries on; on this port the report used to go into one
	log line and the add-on simply never appeared to work. Each failure is kept with the add-on's
	name so the manager screen can show it against that add-on.
	"""
	global _addon_errors
	_addon_errors = []
	try:
		import addonHandler
		import globalPluginHandler
		import importlib

		for addon in addonHandler.getRunningAddons():
			pluginDir = os.path.join(addon.path, "globalPlugins")
			if not os.path.isdir(pluginDir):
				continue
			for entry in sorted(os.listdir(pluginDir)):
				if entry.startswith("_"):
					continue
				full = os.path.join(pluginDir, entry)
				if entry.endswith(".py"):
					mod_name = entry[:-3]
				elif os.path.isdir(full) and os.path.isfile(os.path.join(full, "__init__.py")):
					mod_name = entry
				else:
					continue
				module = "globalPlugins." + mod_name
				try:
					importlib.import_module(module)
				except Exception:
					_addon_errors.append(
						{"name": addon.name, "plugin": entry, "error": traceback.format_exc(limit=3)},
					)
					_log("add-on %s: plugin %s failed to import" % (addon.name, entry))
	except Exception:
		_log("add-on error scan failed: " + traceback.format_exc())


def get_addon_errors():
	"""Every add-on plugin that failed to import, for the manager to show."""
	return list(_addon_errors)


def dump():
	if not _booted and _nvda_status == "Not booted":
		_report()
	return _nvda_status + "\n" + "\n".join(lines[-20:])
