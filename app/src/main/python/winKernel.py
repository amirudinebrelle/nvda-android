"""Android stand-ins for the Windows kernel helpers NVDA imports."""

import datetime

LOAD_WITH_ALTERED_SEARCH_PATH = 0x00000008


class FILETIME:
	def __init__(self, low=0, high=0):
		self.dwLowDateTime = low
		self.dwHighDateTime = high

	def as_int(self):
		return (self.dwHighDateTime << 32) | self.dwLowDateTime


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


_EPOCH = datetime.datetime(1601, 1, 1, tzinfo=datetime.timezone.utc)


def time_tToFileTime(timestamp):
	delta = datetime.datetime.fromtimestamp(timestamp, datetime.timezone.utc) - _EPOCH
	value = int(delta.total_seconds() * 10_000_000)
	return FILETIME(value & 0xFFFFFFFF, value >> 32)


def FileTimeToSystemTime(fileTime):
	value = fileTime.as_int() if hasattr(fileTime, "as_int") else int(fileTime)
	moment = _EPOCH + datetime.timedelta(microseconds=value // 10)
	out = SYSTEMTIME()
	out.wYear = moment.year
	out.wMonth = moment.month
	out.wDay = moment.day
	out.wDayOfWeek = moment.isoweekday() % 7
	out.wHour = moment.hour
	out.wMinute = moment.minute
	out.wSecond = moment.second
	out.wMilliseconds = moment.microsecond // 1000
	return out


def SystemTimeToTzSpecificLocalTime(unusedTimezone, systemTime):
	out = SYSTEMTIME()
	out.wYear = systemTime.wYear
	out.wMonth = systemTime.wMonth
	out.wDayOfWeek = systemTime.wDayOfWeek
	out.wDay = systemTime.wDay
	out.wHour = systemTime.wHour
	out.wMinute = systemTime.wMinute
	out.wSecond = systemTime.wSecond
	out.wMilliseconds = systemTime.wMilliseconds
	return out

MOVEFILE_REPLACE_EXISTING = 0x1
MOVEFILE_COPY_ALLOWED = 0x2


def moveFileEx(source, destination, flags=0):
	import os

	try:
		os.replace(source, destination)
		return True
	except OSError:
		return False


def copyFile(source, destination, failIfExists=False):
	import shutil

	try:
		shutil.copyfile(source, destination)
		return True
	except OSError:
		return False
