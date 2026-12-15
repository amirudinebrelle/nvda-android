# -*- coding: UTF-8 -*-
# A part of NonVisual Desktop Access (NVDA), reduced for the Android port.
# Copyright (C) 2006-2026 NV Access Limited
# This file may be used under the terms of the GNU General Public License, version 2 or later.
"""What NVDA add-ons expect from ui, on a device with no windows.

Add-ons announce things with ``ui.message`` and ``ui.browseableMessage`` more than with any
other call, so the port needs both for add-on code to run at all. There is no wx here: a
message is spoken, and a browseable message is spoken and kept in the reader's line history
instead of opening a dialog nobody could read with a screen reader that has no focus.
"""

from logHandler import log


def message(text: str) -> None:
	"""Speak a line, the way NVDA's status-bar style message does."""
	try:
		import reader

		reader.on_focus(str(text))
	except Exception:
		log.exception("ui.message failed: %r" % (text,))


def browseableMessage(
	message: str,
	title: str | None = None,
	isHtml: bool = False,
	copyButton: bool = False,
	closeButton: bool = True,
) -> None:
	"""Speak a longer text instead of showing NVDA's browseable-message dialog.

	The arguments match NVDA's signature so add-on code keeps working; the dialog-specific
	ones have nothing to act on here.
	"""
	try:
		import reader

		text = str(message)
		if title:
			text = "%s\n%s" % (title, text)
		reader.on_focus(text)
	except Exception:
		log.exception("ui.browseableMessage failed")
