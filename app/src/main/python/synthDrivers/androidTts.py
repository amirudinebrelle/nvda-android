"""Android speech driver for NVDA: takes speech from NVDA's speech layer and speaks it with the system engine."""

import json
import threading
import traceback
from collections import OrderedDict

from java import jclass

import synthDriverHandler
from speech.commands import IndexCommand

SpeechBridge = jclass("org.talkingeye.nvda.SpeechBridge")


def _reportFailure(message: str):
	"""Make a failure of the Android bridge visible in the app log instead of swallowing it."""
	try:
		import reader

		reader.lines.append("TTS ERROR: " + message)
	except Exception:
		pass


def _notifyFinished(indexes: list[int]):
	"""Tell NVDA's speech manager this utterance is over.

	NVDA tracks the indexes it sent and waits for them to come back before it
	releases the next utterance, so both notifications are required."""
	synth = synthDriverHandler.getSynth()
	for index in indexes:
		try:
			synthDriverHandler.synthIndexReached.notify(synth=synth, index=index)
		except Exception:
			pass
	try:
		synthDriverHandler.synthDoneSpeaking.notify(synth=synth)
	except Exception:
		pass


def _readBridgeEntries(rawJson: str, fallbackId: str, fallbackLabel: str) -> OrderedDict:
	items = OrderedDict()
	try:
		parsed = json.loads(str(rawJson or "[]"))
		for entry in parsed:
			if isinstance(entry, (list, tuple)) and len(entry) >= 2:
				key = str(entry[0])
				label = str(entry[1] or key)
				if key:
					items[key] = synthDriverHandler.VoiceInfo(key, label)
	except Exception:
		pass
	if not items:
		items[fallbackId] = synthDriverHandler.VoiceInfo(fallbackId, fallbackLabel)
	return items


class SynthDriver(synthDriverHandler.SynthDriver):
	"""Android text to speech with full engine (variant) and voice selection."""

	name = "androidTts"
	description = _("Android speech")

	_pendingIndexes: "OrderedDict[str, list[int]]"
	_nextUtterance: int
	_lock: threading.RLock

	def __init__(self):
		super().__init__()
		self._pendingIndexes = OrderedDict()
		self._nextUtterance = 0
		self._lock = threading.RLock()
		self._rate = 50
		self._pitch = 50
		self._voice = str(SpeechBridge.getCurrentVoice() or "default")
		self._variant = str(SpeechBridge.getCurrentEngine() or "default")

	@classmethod
	def check(cls):
		return True

	supportedSettings = frozenset((
		synthDriverHandler.SynthDriver.VoiceSetting(),
		synthDriverHandler.SynthDriver.VariantSetting(),
		synthDriverHandler.SynthDriver.RateSetting(),
		synthDriverHandler.SynthDriver.PitchSetting(),
	))

	supportedCommands = frozenset((IndexCommand,))

	def _get_availableVoices(self):
		return _readBridgeEntries(SpeechBridge.getVoicesJson(), "default", "Android default")

	def _get_availableVariants(self):
		return _readBridgeEntries(SpeechBridge.getEnginesJson(), "default", "System default")

	def speak(self, speechSequence):
		indexes = []
		parts = []
		for item in speechSequence:
			if isinstance(item, IndexCommand):
				indexes.append(item.index)
			elif isinstance(item, str):
				parts.append(item)
		text = " ".join(parts).strip()
		if not text:
			_notifyFinished(indexes)
			return
		with self._lock:
			self._nextUtterance += 1
			utteranceId = "nvda-%d" % self._nextUtterance
			self._pendingIndexes[utteranceId] = indexes
		if not SpeechBridge.isAttached():
			with self._lock:
				self._pendingIndexes.pop(utteranceId, None)
			_reportFailure("SpeechBridge is not attached")
			_notifyFinished(indexes)
			return
		try:
			SpeechBridge.speak(text, utteranceId)
		except Exception:
			with self._lock:
				self._pendingIndexes.pop(utteranceId, None)
			_reportFailure(traceback.format_exc().splitlines()[-1])
			_notifyFinished(indexes)

	def onUtteranceDone(self, utteranceId=None):
		"""Called from Kotlin when the Android engine finishes one utterance.

		Each utterance has its own index list, so a stop callback from an older
		utterance can never release the indexes of the new one."""
		indexes = None
		with self._lock:
			if utteranceId:
				indexes = self._pendingIndexes.pop(utteranceId, None)
			elif self._pendingIndexes:
				_, indexes = self._pendingIndexes.popitem(last=False)
		if indexes is None:
			return
		_notifyFinished(indexes)

	def is_idle(self) -> bool:
		with self._lock:
			return not self._pendingIndexes

	def cancel(self):
		with self._lock:
			self._pendingIndexes.clear()
		try:
			SpeechBridge.stop()
		except Exception:
			_reportFailure(traceback.format_exc().splitlines()[-1])

	def _get_voice(self):
		current = str(SpeechBridge.getCurrentVoice() or self._voice or "default")
		voices = self.availableVoices
		return current if current in voices else next(iter(voices))

	def _set_voice(self, value):
		self._voice = str(value or "default")
		try:
			SpeechBridge.setVoice(self._voice)
		except Exception:
			_reportFailure(traceback.format_exc().splitlines()[-1])

	def _get_variant(self):
		current = str(SpeechBridge.getCurrentEngine() or self._variant or "default")
		variants = self.availableVariants
		return current if current in variants else next(iter(variants))

	def _set_variant(self, value):
		self._variant = str(value or "default")
		try:
			SpeechBridge.setEngine(self._variant)
		except Exception:
			_reportFailure(traceback.format_exc().splitlines()[-1])

	def _get_rate(self):
		return self._rate

	def _get_pitch(self):
		return self._pitch

	def _set_pitch(self, value):
		# NVDA's pitch is 0 to 100 with 50 in the middle, which is Android's 0.5 to 2.0 centred on 1.0.
		self._pitch = int(value)
		scale = max(0.5, min(2.0, self._pitch / 50.0))
		try:
			SpeechBridge.setPitch(scale)
		except Exception:
			_reportFailure(traceback.format_exc().splitlines()[-1])

	def _set_rate(self, value):
		# NVDA's rate is 0 to 100. Android's engine takes a multiplier, where 1.0 is the
		# normal speed, so 50 stays the middle and the ends of the slider stay usable.
		self._rate = int(value)
		scale = max(0.5, min(3.0, self._rate / 50.0))
		try:
			SpeechBridge.setRate(scale)
		except Exception:
			_reportFailure(traceback.format_exc().splitlines()[-1])
