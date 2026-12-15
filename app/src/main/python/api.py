"""طبقة أندرويد الأولية بدل api بتاعة NVDA.
دلوقتي بترجّع فراغ، ولما نكتب جسر الشاشة هتتربط بخدمة الوصول."""

_caret = None
_focus = None
_review = None
_navigator = None


def getFocusObject():
	return _focus


def setFocusObject(obj):
	global _focus
	_focus = obj


def getCaretObject():
	return _caret


def getReviewPosition():
	return _review


def setReviewPosition(pos, *args, **kwargs):
	global _review
	_review = pos


def getNavigatorObject():
	return _navigator


def setNavigatorObject(obj, *args, **kwargs):
	global _navigator
	_navigator = obj


def getDesktopObject():
	return None


def setDesktopObject(obj):
	pass


def getForegroundObject():
	return None


def setForegroundObject(obj):
	pass


def isCursorManager(obj):
	return False


def isTypingProtected():
	return False


def getFocusAncestors():
	return []


def getFocusDifferenceLevel():
	return None


def copyToClipboard(text):
	pass


def getStatusBarText(obj):
	return None


def filterFileName(name):
	"""Android accepts most characters in file names; strip only the illegal ones."""
	if not name:
		return name
	invalid = '<>:"/\\|?*'
	cleaned = "".join("_" if ch in invalid else ch for ch in name)
	return cleaned.strip() or "_"
