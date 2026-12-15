"""Android stand-in for the Windows shlobj library."""

import enum


class FolderId(enum.IntEnum):
	RoamingAppData = 0
	LocalAppData = 1
	Documents = 2
	Desktop = 3
	Profile = 4


def SHGetKnownFolderPath(folderId, *args, **kwargs):
	return ""
