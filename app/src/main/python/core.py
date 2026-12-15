"""بديل أندرويد لـ core بتاع NVDA.
core في NVDA هو تطبيق wx كامل، وده مالوش وجود على أندرويد.
اللي بنحتاجه منه دلوقتي: requestPump، اللي بيخلّي طابور المهام يشتغل."""

import threading

_pending = threading.Event()
_pump = None
_thread = None
_lock = threading.Lock()


def setPumpFunction(fn):
	global _pump
	_pump = fn


def _doPump():
	fn = _pump
	if fn is None:
		return
	try:
		fn()
	except Exception:
		pass


def _worker():
	while True:
		_pending.wait()
		_pending.clear()
		_doPump()


def _ensureThread():
	global _thread
	with _lock:
		if _thread is None:
			_thread = threading.Thread(target=_worker, name="nvda-core-pump", daemon=True)
			_thread.start()


def requestPump(immediate=False):
	if immediate:
		_doPump()
		return
	_ensureThread()
	_pending.set()


def callLater(delay, func, *args, **kwargs):
	timer = threading.Timer(delay, func, args, kwargs)
	timer.daemon = True
	timer.start()
	return timer
