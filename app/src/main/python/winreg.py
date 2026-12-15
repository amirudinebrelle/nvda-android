"""Android stand-in for the Windows registry module."""

HKEY_LOCAL_MACHINE = 0x80000002
HKEY_CURRENT_USER = 0x80000001
KEY_WOW64_32KEY = 0x0200
KEY_READ = 0x20019
KEY_WRITE = 0x20006


def OpenKey(*args, **kwargs):
	raise OSError("the registry does not exist on Android")


def QueryValueEx(*args, **kwargs):
	raise OSError("the registry does not exist on Android")


def CloseKey(*args, **kwargs):
	return None
