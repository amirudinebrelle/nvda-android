"""The main menu NVDA add-ons build, kept so their items can be shown and run.

On Windows an add-on adds an item to NVDA's Tools menu with
`gui.mainFrame.sysTrayIcon.menu.Append(...)` and wires the click with
`gui.mainFrame.sysTrayIcon.Bind(wx.EVT_MENU, handler, id=...)`. This port had only a permissive
stub for `gui`, so those calls returned a number and did nothing: the add-on loaded, said nothing,
and its item never appeared. This module is a real menu that records what an add-on appends and
what it binds, and it runs the handler when the item is chosen.
"""

import traceback

from logHandler import log

_items = []
_bindings = {}
_nextId = 40000


class MenuItem:
	def __init__(self, itemId, label, func=None):
		self.id = itemId
		self.label = label
		self.func = func
		self.enabled = True
		self.checked = False

	def GetItemLabel(self):
		return self.label

	def SetItemLabel(self, label):
		self.label = label

	def Enable(self, enable=True):
		self.enabled = enable
		return True

	def Check(self, check=True):
		self.checked = check

	def IsChecked(self):
		return self.checked


class Menu:
	"""A wx.Menu with just the calls add-ons make."""

	def __init__(self):
		self.items = []

	def Append(self, itemId, label="", func=None, *args, **kwargs):
		if not isinstance(itemId, int):
			# Some add-ons pass (label, helpString) and take the id from the return value.
			if isinstance(itemId, str):
				label, itemId = itemId, _newId()
			else:
				itemId = _newId()
		if itemId < 0 or any(item.id == itemId for item in _allItems()):
			# wx.ID_ANY is -1: every add-on that passes it would otherwise share one id.
			itemId = _newId()
		if not isinstance(label, str):
			label = str(label) if isinstance(label, (int, float)) else ""
		item = MenuItem(itemId, label, func if callable(func) else None)
		self.items.append(item)
		return item

	def AppendMenu(self, itemId, label, submenu, *args, **kwargs):
		item = MenuItem(itemId, label)
		item.submenu = submenu
		self.items.append(item)
		return item

	def AppendSubMenu(self, submenu, label, helpString="", *args, **kwargs):
		item = MenuItem(_newId(), label)
		item.submenu = submenu
		self.items.append(item)
		return item

	def AppendSeparator(self, *args, **kwargs):
		self.items.append(MenuItem(_newId(), "-"))

	def Insert(self, pos, itemId, label="", func=None, *args, **kwargs):
		item = MenuItem(itemId, label, func if callable(func) else None)
		self.items.insert(pos, item)
		return item

	def InsertSeparator(self, pos):
		self.items.insert(pos, MenuItem(_newId(), "-"))

	def Remove(self, itemId):
		self.items = [item for item in self.items if item.id != itemId]

	def Delete(self, itemId):
		self.Remove(itemId)

	def Destroy(self, itemId=None):
		if itemId is None:
			self.items = []
		else:
			self.Remove(itemId)

	def GetMenuItemCount(self):
		return len(self.items)

	def GetMenuItems(self):
		return list(self.items)

	def FindItemById(self, itemId):
		for item in self.items:
			if item.id == itemId:
				return item
		return None

	def IndexOf(self, itemId):
		for index, item in enumerate(self.items):
			if item.id == itemId:
				return index
		return -1

	def Enable(self, itemId, enable=True):
		item = self.FindItemById(itemId)
		if item is not None:
			item.enable = enable

	def Check(self, itemId, check=True):
		item = self.FindItemById(itemId)
		if item is not None:
			item.checked = check


def _itemId(candidate):
	"""The numeric id of whatever an add-on passed to Bind: an id, or the menu item itself."""
	if candidate is None:
		return None
	if isinstance(candidate, MenuItem):
		return candidate.id
	if isinstance(candidate, int) and candidate >= 0:
		return candidate
	return None


def _newId():
	global _nextId
	_nextId += 1
	return _nextId


class SysTrayIcon:
	"""NVDA's tray icon, of which add-ons use only the menu and the event binding."""

	def __init__(self):
		self.menu = Menu()
		self.toolsMenu = Menu()
		self.preferencesMenu = Menu()
		self.helpMenu = Menu()
		self.settingsMenu = self.preferencesMenu

	def Bind(self, eventType, handler, source=None, id=None, id2=None):
		# wx accepts the id, or the menu item itself, as the thing being bound.
		for candidate in (id, source, id2):
			target = _itemId(candidate)
			if target is not None:
				_bindings[target] = handler
		return True

	def BindEVT_MENU(self, handler, id):
		_bindings[int(id)] = handler

	def Unbind(self, eventType, handler=None, id=None, **kwargs):
		if id is not None:
			_bindings.pop(int(id), None)
		return True

	def Destroy(self):
		return True

	def ShowBalloonTip(self, *args, **kwargs):
		return True


class MainFrame:
	def __init__(self):
		self.sysTrayIcon = SysTrayIcon()


_mainFrame = MainFrame()


def install():
	"""Put this module's objects into the `gui` module an add-on imports."""
	import sys

	module = sys.modules.get("gui")
	if module is None:
		return
	module.mainFrame = _mainFrame
	module.getDesktop = lambda: _mainFrame
	module.runScriptModalDialog = lambda *a, **k: None
	module.NVDASettingsDialog = None


def mainFrame():
	return _mainFrame


def _allItems():
	icon = _mainFrame.sysTrayIcon
	return list(icon.menu.items) + list(icon.toolsMenu.items)


def contributions():
	"""The add-on items that belong in NVDA's Tools menu, in the order they were added.

	An add-on may append to the Tools submenu (`sysTrayIcon.toolsMenu`, which is what NVDA's own
	documentation shows) or straight to the main menu; both belong under Tools here.
	"""
	result = []
	seen = set()
	icon = _mainFrame.sysTrayIcon
	for item in list(icon.toolsMenu.items) + list(icon.menu.items):
		if item.label in ("", "-") or item.id in seen:
			continue
		seen.add(item.id)
		result.append({"id": item.id, "label": item.label})
	return result


def invoke(itemId):
	"""Run the handler an add-on bound to this item. Returns True when something ran."""
	itemId = int(itemId)
	handler = _bindings.get(itemId)
	if handler is None:
		item = _mainFrame.sysTrayIcon.toolsMenu.FindItemById(itemId)
		if item is None:
			item = _mainFrame.sysTrayIcon.menu.FindItemById(itemId)
		handler = getattr(item, "func", None) if item is not None else None
	if handler is None:
		log.info("add-on menu item %s has no handler" % itemId)
		return False
	try:
		import wx

		class _Event:
			def __init__(self, itemId):
				self.Id = itemId
				self.IsChecked = lambda: False
				self.GetEventObject = lambda: _mainFrame

		handler(_Event(itemId))
	except TypeError:
		handler()
	except Exception:
		log.error("add-on menu item %s failed: %s" % (itemId, traceback.format_exc()))
		return False
	return True
