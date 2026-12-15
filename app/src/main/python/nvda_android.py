"""Android layer: stand-ins for the modules NVDA calls that do not exist on Android."""

import builtins
import sys
import types

_installed = False


_reported = set()


def _reportMissing(moduleName, attribute):
	"""Say once, in the diagnostic log, that a Windows call is being stubbed.

	The stub keeps returning zero so nothing breaks, but silence is what hid the detect_secrets
	failure until it appeared somewhere else entirely.
	"""
	# Who reached the stub matters as much as what they reached: an add-on that half works is
	# explained by the line "stubbed ... from addons/<name>", not by the interface name alone.
	caller = _addonCaller()
	key = (moduleName, attribute, caller)
	if key in _reported:
		return
	_reported.add(key)
	try:
		import _diag

		_diag.log(
			"stubbed Windows call: " + str(moduleName) + "." + str(attribute)
			+ (" from addons/" + caller if caller else ""),
		)
	except Exception:
		pass


def _addonCaller():
	"""The add-on whose code is asking for the stub, if it is an add-on asking."""
	try:
		import inspect

		for frame in inspect.stack()[2:12]:
			path = frame.filename or ""
			if "/addons/" in path or "\\addons\\" in path:
				parts = path.replace("\\", "/").split("/addons/", 1)[1].split("/")
				return parts[0]
	except Exception:
		pass
	return ""


class _Permissive(types.ModuleType):
	def __getattr__(self, name):
		if name.startswith("__"):
			raise AttributeError(name)
		fn = lambda *args, **kwargs: 0
		setattr(self, name, fn)
		_reportMissing(getattr(self, "__name__", "?"), name)
		return fn


def _make(name, attrs=None):
	module = _Permissive(name)
	module.__path__ = []
	if attrs:
		for key, value in attrs.items():
			setattr(module, key, value)
	sys.modules[name] = module
	return module


def _install_stub_finder(prefixes):
	import importlib.abc
	import importlib.machinery

	class _StubFinder(importlib.abc.MetaPathFinder, importlib.abc.Loader):
		def find_spec(self, fullname, path=None, target=None):
			top = fullname.split(".", 1)[0]
			if top in prefixes and fullname not in sys.modules:
				return importlib.machinery.ModuleSpec(fullname, self, is_package=True)
			return None

		def create_module(self, spec):
			module = _Permissive(spec.name)
			module.__path__ = []
			return module

		def exec_module(self, module):
			pass

	if not any(getattr(f, "_nvda_android_stub_finder", False) for f in sys.meta_path):
		finder = _StubFinder()
		finder._nvda_android_stub_finder = True
		sys.meta_path.append(finder)


_WX_CONSTANTS = {}
_WX_NEXT = 1000


class _WxObject:
	"""What a wx widget looks like to an add-on that only builds a window it will never show."""

	def __init__(self, *args, **kwargs):
		self._shown = False

	def __getattr__(self, name):
		if name.startswith("__"):
			raise AttributeError(name)
		return lambda *args, **kwargs: None

	def Show(self, *args, **kwargs):
		self._shown = True
		return True

	def ShowModal(self, *args, **kwargs):
		return _WX_CONSTANTS.setdefault("ID_OK", 5100)

	def Destroy(self, *args, **kwargs):
		return True

	def __getitem__(self, key):
		return None


def _wxClass(name):
	return type(name, (_WxObject,), {})


def _install_wx():
	"""Make `wx` usable for the add-ons that build a window at import time.

	The permissive stub answered every name with a function, so `class MyDialog(wx.Dialog)` raised
	"function() argument 'code' must be code" and the whole add-on failed to import. Class-looking
	names now return a real class, and constants return a stable number, so an add-on imports and
	its commands exist even though this port never draws its window.
	"""
	import sys

	module = sys.modules.get("wx")
	if module is None:
		return

	class _WxModule(type(sys)):
		def __getattr__(self, name):
			if name.startswith("__"):
				raise AttributeError(name)
			if name[:1].isupper() and not name.isupper():
				value = _wxClass(name)
				setattr(self, name, value)
				return value
			value = _WX_CONSTANTS.setdefault(name, _WX_NEXT + len(_WX_CONSTANTS))
			setattr(self, name, value)
			return value

	module.__class__ = _WxModule
	for name in ("Dialog", "Frame", "Panel", "Button", "TextCtrl", "ListBox", "StaticText",
			"BoxSizer", "Menu", "MenuItem", "App", "Notebook", "Choice", "CheckBox", "Sizer"):
		setattr(module, name, _wxClass(name))
	module.ID_OK = _WX_CONSTANTS.setdefault("ID_OK", 5100)
	module.ID_CANCEL = _WX_CONSTANTS.setdefault("ID_CANCEL", 5101)
	module.ID_ANY = -1
	module.VERTICAL = _WX_CONSTANTS.setdefault("VERTICAL", 1)
	module.HORIZONTAL = _WX_CONSTANTS.setdefault("HORIZONTAL", 2)
	module.EXPAND = _WX_CONSTANTS.setdefault("EXPAND", 4)
	module.ALL = _WX_CONSTANTS.setdefault("ALL", 8)


def install():
	global _installed
	if _installed:
		return
	_installed = True
	if not hasattr(builtins, "WindowsError"):
		builtins.WindowsError = OSError
	_make("NVDAHelper")
	_make(
		"_buildVersion",
		{
			"version_year": 2026,
			"version_major": 3,
			"version_minor": 2,
			"version": "2026.3.2",
			"version_build": 0,
			"publisher": "Talking Eye",
			"updateVersionType": None,
		},
	)
	stub_packages = (
		"appModules", "browseMode", "comtypes", "detect_secrets", "eventHandler",
		"globalCommands", "gui", "installer", "keyboardHandler", "louis",
		"mouseHandler", "serial", "speechViewer", "winAPI", "winUser",
		"windowUtils", "wx", "NVDAObjects", "mathPres", "requests", "louisHelper",
		"braille", "brailleTables", "brailleInput", "brailleDisplayDrivers", "hwIo",
	)
	for name in stub_packages:
		_make(name)
	_install_stub_finder(set(stub_packages) | {"NVDAHelper"})
	# speechViewer must report inactive so speech.speak does not push every utterance into a stub.
	sys.modules["speechViewer"].isActive = False
	# "ui" is deliberately absent: the port ships a real ui.py (message, browseableMessage), so
	# add-ons that announce themselves through NVDA's own API are heard instead of hitting a stub.
	_make("winVersion", {"getWinVersion": lambda: (10, 0, 0), "isWin10": lambda: True, "isWin11": lambda: False})
	sys.modules["comtypes"].COMError = OSError
	_make("detect_secrets.core")
	_make("detect_secrets.core.scan", {"scan_line": lambda *a, **k: []})
	# NVDA redacts secrets in log messages with `with default_settings():`. A permissive stub
	# returned 0 there and made every redacted log call raise, so the stub is a real, empty
	# context manager instead.
	import contextlib

	_make("detect_secrets.settings", {"default_settings": contextlib.nullcontext})
	_install_wx()
	sys.modules["wx"].__path__ = []
	import blockAction as _blockAction
	sys.modules["gui"].blockAction = _blockAction
	sys.modules["gui.blockAction"] = _blockAction
	# The `gui` module is a permissive stub, so an add-on that adds its item to NVDA's Tools menu
	# was appending to nothing. android_menu gives it a real menu that records the item and the
	# handler bound to it, so the item can be shown and run.
	import android_menu

	android_menu.install()
