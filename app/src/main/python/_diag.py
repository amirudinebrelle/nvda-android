"""One place that writes lines to the app's diagnostic log.

Importable on its own, because NVDA's audio layer uses it before reader.py has finished
booting. It never raises: a diagnostic that breaks speech would be worse than no diagnostic.
"""

import time

try:
	from java import jclass
except Exception:  # outside the app, e.g. a desktop run without the stub
	jclass = None

_Sink = None
_lines = []
_last = {}


def _sink():
	global _Sink
	if _Sink is None:
		try:
			_Sink = jclass("org.talkingeye.nvda.DiagnosticLog")
		except Exception:
			return None
	return _Sink


def log(text):
	"""Write one line to the app log, and keep a bounded copy in memory."""
	text = str(text)
	try:
		_lines.append(text)
		if len(_lines) > 2000:
			del _lines[:-2000]
	except Exception:
		pass
	sink = _sink()
	if sink is None:
		return
	try:
		sink.add(text)
	except Exception:
		pass


def log_throttled(key, text, interval=1.0):
	"""Write at most one line per key per interval, with a count of what was held back."""
	now = time.monotonic()
	state = _last.get(key)
	if state is None:
		_last[key] = [now, 0]
		log(text)
		return
	if now - state[0] >= interval:
		held = state[1]
		state[0] = now
		state[1] = 0
		log(text + (" (and %d more like it)" % held if held else ""))
	else:
		state[1] += 1


def recent(count=40):
	return _lines[-count:]
