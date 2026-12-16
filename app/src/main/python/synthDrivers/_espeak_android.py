"""Locates the eSpeak NG library and its data on Android, and on a desktop for testing.

The library ships prebuilt in the APK under lib/<abi>/libespeak-ng.so, so the app's own
native library directory is the place to look first on a device. The data directory is
copied out of assets on first run by the Kotlin side, which leaves a marker file inside it.

Every candidate that fails is kept so the driver can log the real dlopen error instead of
a generic "could not load" message.
"""

import os

LIB_NAME = "libespeak-ng.so"
DATA_NAME = "espeak-ng-data"


def _application():
	"""The Android application object, or None when this is not running under Chaquopy."""
	try:
		from java import jclass

		python = jclass("com.chaquo.python.Python")
		return python.getPlatform().getApplication()
	except Exception:
		return None


def _filesDir():
	app = _application()
	if app is None:
		return None
	try:
		return str(app.createDeviceProtectedStorageContext().getFilesDir().getAbsolutePath())
	except Exception:
		try:
			return str(app.getFilesDir().getAbsolutePath())
		except Exception:
			return None


def _nativeLibraryDir():
	app = _application()
	if app is None:
		return None
	try:
		return str(app.getApplicationInfo().nativeLibraryDir)
	except Exception:
		return None


def libraryCandidates(appDir=None):
	"""Every path worth trying for the shared library, most likely first."""
	candidates = []
	for env in ("NVDA_ESPEAK_LIB", "ESPEAK_LIB"):
		value = os.environ.get(env)
		if value:
			candidates.append(value)
	# A bare name lets the Android linker search the app's own library namespace.
	candidates.append(LIB_NAME)
	nativeDir = _nativeLibraryDir()
	if nativeDir:
		candidates.append(os.path.join(nativeDir, LIB_NAME))
	if appDir:
		candidates.append(os.path.join(appDir, "synthDrivers", LIB_NAME))
		candidates.append(os.path.join(appDir, LIB_NAME))
	filesDir = _filesDir()
	if filesDir:
		candidates.append(os.path.join(filesDir, LIB_NAME))
	return candidates


def dataCandidates(appDir=None):
	"""Every path worth trying for the espeak-ng-data directory, most likely first."""
	candidates = []
	for env in ("NVDA_ESPEAK_DATA", "ESPEAK_DATA_PATH"):
		value = os.environ.get(env)
		if value:
			candidates.append(value)
	filesDir = _filesDir()
	if filesDir:
		candidates.append(os.path.join(filesDir, DATA_NAME))
	if appDir:
		candidates.append(os.path.join(appDir, "synthDrivers", DATA_NAME))
		candidates.append(os.path.join(appDir, DATA_NAME))
		candidates.append(os.path.join(appDir, "assets", DATA_NAME))
	candidates.append(os.path.join(os.path.dirname(os.path.abspath(__file__)), DATA_NAME))
	candidates.append(os.path.join(os.getcwd(), DATA_NAME))
	return candidates


def _looksLikeData(path):
	"""The data directory is only usable when its voice index is there."""
	return bool(path) and os.path.isfile(os.path.join(path, "phontab")) and os.path.isfile(os.path.join(path, "phondata"))


def ensureData():
	"""Ask the Kotlin side to copy the data out of assets on first run."""
	app = _application()
	if app is None:
		return None
	try:
		from java import jclass

		EspeakData = jclass("org.talkingeye.nvda.EspeakData")
		path = EspeakData.ensure(app)
		return str(path) if path else None
	except Exception:
		return None


def findData(appDir=None):
	"""The data directory, copying it out of the APK assets first when needed."""
	if _application() is not None and not any(_looksLikeData(p) for p in dataCandidates(appDir)):
		ensureData()
	for path in dataCandidates(appDir):
		if _looksLikeData(path):
			return path
	return None


def preload():
	"""Ask Android to load the library first, so ctypes only has to find what is loaded."""
	app = _application()
	if app is None:
		return None
	try:
		from java import jclass

		EspeakLibrary = jclass("org.talkingeye.nvda.EspeakLibrary")
		return str(EspeakLibrary.load())
	except Exception:
		return None


def loadLibrary(appDir=None):
	"""Load the library, returning (handle, path, errors)."""
	import ctypes

	preload()
	errors = []
	handle = None
	used = None
	for path in libraryCandidates(appDir):
		try:
			handle = ctypes.CDLL(path, mode=ctypes.RTLD_GLOBAL)
			used = path
			break
		except OSError as exc:
			errors.append("%s: %s" % (path, exc))
	return handle, used, errors
