"""Android audio output for NVDA's layers.

NVDA's synthesizer bindings hand raw PCM to a WavePlayer and expect it to block when the
buffer is full, so the audio device paces the speech. Android's AudioTrack does exactly
that with a blocking write, so this module is a thin layer over a Kotlin sink that owns the
AudioTrack. Nothing here decodes anything: the bytes are already 16 bit PCM in the format
the caller asked for.
"""

import enum
import traceback

import _diag

from java import jclass

EspeakAudio = jclass("org.talkingeye.nvda.EspeakAudio")


class AudioPurpose(enum.Enum):
	"""Why a stream of audio exists. NVDA's own names, so its callers work unchanged."""

	SPEECH = enum.auto()
	SOUNDS = enum.auto()


# Kept for the earlier stub's callers, which used these names.
AudioPurpose.AUDIO_GENERAL = AudioPurpose.SOUNDS
AudioPurpose.AUDIO_SPEECH = AudioPurpose.SPEECH


class WavePlayer:
	def __init__(
		self,
		channels=1,
		samplesPerSec=44100,
		bitsPerSample=16,
		outputDevice=None,
		wantDucking=False,
		purpose=AudioPurpose.SPEECH,
	):
		self.channels = int(channels)
		self.samplesPerSec = int(samplesPerSec)
		self.bitsPerSample = int(bitsPerSample)
		self.purpose = purpose
		self._open = False

	def open(self):
		if self._open:
			return
		try:
			ready = bool(EspeakAudio.open(self.samplesPerSec, self.channels, self.bitsPerSample))
		except Exception:
			_diag.log("WavePlayer.open raised: " + traceback.format_exc())
			raise
		self._open = ready
		_diag.log(
			"WavePlayer.open rate=%d channels=%d bits=%d ready=%r %s"
			% (self.samplesPerSec, self.channels, self.bitsPerSample, ready, EspeakAudio.describe()),
		)
		if not ready:
			_diag.log_throttled("open-failed", "WavePlayer.open: no playable AudioTrack, speech would be silent")

	def feed(self, data, size=None, onDone=None):
		"""Queue a chunk. Blocks while the buffer is full, so speech runs at real speed.

		@param data: bytes, or a ctypes pointer with C{size} giving its length.
		@param onDone: called once the chunk has been handed to the device. Index marks use
			this; they may fire up to one buffer length early, which no listener can hear.
		"""
		if not self._open:
			self.open()
		payload = _asBytes(data, size)
		if payload and self._open:
			gen_before = int(EspeakAudio.currentGeneration())
			try:
				written = int(EspeakAudio.write(payload))
			except Exception:
				_diag.log_throttled("feed-raised", "WavePlayer.feed raised: " + traceback.format_exc())
				written = 0
			_diag.log_throttled(
				"feed",
				"WavePlayer.feed %d bytes, accepted %d, open=%r" % (len(payload), written, self._open),
			)
			if written < len(payload) and int(EspeakAudio.currentGeneration()) == gen_before:
				_diag.log_throttled(
					"short-write",
					"WavePlayer.feed dropped %d of %d bytes %s"
					% (len(payload) - written, len(payload), EspeakAudio.describe()),
				)
		if onDone is not None:
			onDone()

	def sync(self):
		"""Block until everything written so far has actually been played."""
		if self._open:
			EspeakAudio.drain()
			_diag.log_throttled("sync", "WavePlayer.sync done %s" % (EspeakAudio.describe(),), interval=5.0)

	def idle(self):
		"""Mark the current run of audio as finished: wait for it to drain."""
		self.sync()

	def stop(self):
		"""Cancel: drop queued audio. Logged so its order against open and feed stays visible."""
		if self._open:
			_diag.log("WavePlayer.stop open=True %s" % (EspeakAudio.describe(),))
		else:
			_diag.log_throttled("stop-closed", "WavePlayer.stop before the sink was opened")
		if self._open:
			EspeakAudio.stop()

	def pause(self, switch):
		_diag.log("WavePlayer.pause(%r) open=%r" % (bool(switch), self._open))
		if self._open:
			EspeakAudio.pause(bool(switch))

	def close(self):
		if self._open:
			EspeakAudio.close()
			self._open = False
			_diag.log("WavePlayer.close")

	def setIdle(self):
		pass

	def setIdleDoneCallback(self, cb):
		pass

	@property
	def idleState(self):
		return not self._open

	@property
	def deviceName(self):
		return "android"

	def __del__(self):
		try:
			self.close()
		except Exception:
			pass


def _asBytes(data, size=None):
	"""Accept bytes or a ctypes pointer, the two shapes NVDA's bindings pass."""
	if isinstance(data, (bytes, bytearray, memoryview)):
		return bytes(data)
	try:
		import ctypes

		if isinstance(data, ctypes.c_void_p):
			if not size:
				return b""
			return ctypes.string_at(data, size)
		if isinstance(data, int):
			if not size:
				return b""
			return ctypes.string_at(data, size)
	except Exception:
		pass
	try:
		return bytes(data)
	except Exception:
		return b""


outputDevice = "android"


def getOutputDeviceNames():
	return ["android"]


def _resolve_wave_path(fileName):
	import os

	if not fileName:
		return None
	path = str(fileName)
	if os.path.isabs(path) and os.path.isfile(path):
		return path
	base_dir = os.path.dirname(os.path.abspath(__file__))
	candidates = (
		path,
		os.path.join(base_dir, path),
		os.path.join(base_dir, "waves", os.path.basename(path)),
	)
	for candidate in candidates:
		if os.path.isfile(candidate):
			return candidate
	return None


def _pcm24_to_16(frames):
	"""Downsample little-endian 24-bit PCM samples to signed 16-bit PCM."""
	out = bytearray((len(frames) // 3) * 2)
	j = 0
	for i in range(1, len(frames) - 1, 3):
		out[j] = frames[i]
		out[j + 1] = frames[i + 1]
		j += 2
	return bytes(out)


def playWaveFile(fileName=None, asynchronous=True, **kwargs):
	"""Play a bundled NVDA PCM WAV file through Android's accessibility sonification stream."""
	import wave

	path = _resolve_wave_path(fileName)
	if not path:
		_diag.log("playWaveFile missing file: %r" % (fileName,))
		return False
	try:
		with wave.open(path, "rb") as wf:
			channels = int(wf.getnchannels())
			sampwidth = int(wf.getsampwidth())
			rate = int(wf.getframerate())
			frames = wf.readframes(wf.getnframes())
		if sampwidth == 3:
			frames = _pcm24_to_16(frames)
			sampwidth = 2
		effects = jclass("org.talkingeye.nvda.WaveEffects")
		ok = bool(effects.playPcm(frames, rate, channels, sampwidth * 8, not bool(asynchronous)))
		if not ok:
			_diag.log("playWaveFile(%s) rejected format rate=%d ch=%d bits=%d" % (path, rate, channels, sampwidth * 8))
		return ok
	except Exception:
		_diag.log("playWaveFile(%s) failed: %s" % (fileName, traceback.format_exc()))
		return False
