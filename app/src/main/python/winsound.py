"""Android stand-in for the Windows winsound module."""

MB_ICONHAND = 0x00000010


def MessageBeep(kind=0):
	return None


def Beep(freq, dur):
	return None


def PlaySound(*args, **kwargs):
	return None
