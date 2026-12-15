"""Android stand-ins for the kernel32 entry points NVDA binds."""


class SYSTEMTIME:
	def __init__(self):
		self.wYear = 0
		self.wMonth = 0
		self.wDayOfWeek = 0
		self.wDay = 0
		self.wHour = 0
		self.wMinute = 0
		self.wSecond = 0
		self.wMilliseconds = 0


def LoadLibraryEx(*args, **kwargs):
	return 0
