"""Android stand-in for the Windows easeOfAccess module."""


def _setSubkey(*args, **kwargs):
	return True


class AutoRun:
	pass


def isRunningOnSecureDesktop():
	return False
