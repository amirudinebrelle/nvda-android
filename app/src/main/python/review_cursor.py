"""NVDA's review cursor, over the text this port can see.

NVDA keeps a review cursor that moves through text without moving the system caret or the focus,
so a reader can look around without losing their place. This port has no NVDA TextInfos over
Android nodes, so the cursor runs over the text the accessibility service hands in: an ordered
list of pieces, one per node, which is the same content say all reads.

What is NVDA's here: the units (character, word, line, sentence, paragraph), the three review modes, and the rule that
moving the review cursor never moves focus. What is this port's: the content is a flat list rather
than a document model, so document review and screen review currently review the same text, and
the difference between them is recorded rather than pretended.
"""

import json
import traceback

import _diag
import _l10n

MODES = ("object", "document", "screen")
"""NVDA's review modes, in its own order."""

UNITS = ("character", "word", "line", "sentence", "paragraph")

_mode = "object"
_pieces = []
_piece = 0
_offset = 0
_last_report = ""


def set_content(items, reset=False):
	"""Hand the cursor the text to review, in reading order.

	Only resets cursor position when forced or when the screen content actually changes,
	so consecutive review commands advance through the text instead of jumping back to 0.
	"""
	global _pieces, _piece, _offset
	try:
		pieces = items if isinstance(items, (list, tuple)) else json.loads(items)
	except Exception:
		_diag.log("review: unreadable content: " + traceback.format_exc())
		return _l10n.tr("Invalid review content", "المحتوى غير صالح")
	new_pieces = [str(piece) for piece in pieces]
	if not reset and new_pieces == _pieces:
		_clamp()
		return "ok"
	_pieces = new_pieces
	if reset or _piece >= len(_pieces):
		_piece = 0
		_offset = 0
	else:
		_clamp()
	return "ok"


def has_content():
	return bool(_pieces)


def invalidate():
	"""Clear cached review pieces so the next review command fetches fresh screen text."""
	global _pieces, _piece, _offset
	_pieces = []
	_piece = 0
	_offset = 0


def set_mode(mode):
	"""Switch review mode. NVDA cycles object, document and screen."""
	global _mode
	name = str(mode)
	if name not in MODES:
		return _l10n.tr("Unknown review mode: ", "وضع مراجعة غير معروف: ") + name
	_mode = name
	return "ok"


def next_mode(forward=True):
	index = MODES.index(_mode)
	step = 1 if forward else -1
	return set_mode(MODES[(index + step) % len(MODES)])


def state():
	return json.dumps(
		{
			"mode": _mode,
			"piece": _piece,
			"offset": _offset,
			"pieces": len(_pieces),
			"last": _last_report,
		},
		ensure_ascii=False,
	)


def _current_piece():
	if not _pieces:
		return ""
	return _pieces[min(max(_piece, 0), len(_pieces) - 1)]


def _clamp():
	global _offset
	text = _current_piece()
	_offset = min(max(_offset, 0), max(len(text) - 1, 0))


def _word_bounds(text, offset):
	start = offset
	while start > 0 and not text[start - 1].isspace():
		start -= 1
	end = offset
	while end < len(text) and not text[end].isspace():
		end += 1
	return start, end


def _sentence_spans(text):
	if not text:
		return []
	spans = []
	start = 0
	length = len(text)
	i = 0
	while i < length:
		ch = text[i]
		if ch in ".!?؟؛\n":
			end = i + 1
			while end < length and text[end] in "\"')]}»”’":
				end += 1
			segment = text[start:end].strip()
			if segment:
				spans.append((start, end))
			i = end
			while i < length and text[i].isspace():
				i += 1
			start = i
			continue
		i += 1
	if start < length and text[start:].strip():
		spans.append((start, length))
	return spans or [(0, length)]


def _paragraph_spans(text):
	if not text:
		return []
	spans = []
	start = 0
	length = len(text)
	for i, ch in enumerate(text):
		if ch == "\n":
			if text[start:i].strip():
				spans.append((start, i))
			start = i + 1
	if start < length and text[start:].strip():
		spans.append((start, length))
	return spans or [(0, length)]


def _spans_for_unit(text, unit):
	if unit == "sentence":
		return _sentence_spans(text)
	if unit == "paragraph":
		return _paragraph_spans(text)
	return [(0, len(text))]


def _span_index_at(spans, offset):
	for idx, (start, end) in enumerate(spans):
		if start <= offset < end:
			return idx
	for idx, (start, _) in enumerate(spans):
		if offset < start:
			return idx
	return max(len(spans) - 1, 0)


def set_piece(index):
	"""Sync the review cursor to a specific screen piece without resetting on unchanged steps."""
	global _piece, _offset
	if not _pieces:
		_piece = 0
		_offset = 0
		return
	_piece = min(max(int(index), 0), len(_pieces) - 1)
	_offset = 0


def move(unit, forward=True):
	"""Move the review cursor one unit and return what is now under it."""
	global _piece, _offset, _last_report
	unit = str(unit)
	if unit not in UNITS:
		return _l10n.tr("Unknown review unit: ", "وحدة مراجعة غير معروفة: ") + unit
	if not _pieces:
		return _l10n.tr("No text to review", "لا يوجد نص للمراجعة")
	_clamp()
	text = _current_piece()

	if unit == "character":
		if forward:
			if _offset + 1 < len(text):
				_offset += 1
			elif _piece + 1 < len(_pieces):
				_piece += 1
				_offset = 0
		else:
			if _offset > 0:
				_offset -= 1
			elif _piece > 0:
				_piece -= 1
				_offset = max(len(_current_piece()) - 1, 0)
	elif unit == "word":
		start, end = _word_bounds(text, _offset)
		if forward:
			_offset = end
			while _offset < len(text) and text[_offset].isspace():
				_offset += 1
			if _offset >= len(text):
				if _piece + 1 < len(_pieces):
					_piece += 1
					_offset = 0
				else:
					_offset = max(len(text) - 1, 0)
		else:
			if start > 0:
				pos = start - 1
				while pos > 0 and text[pos].isspace():
					pos -= 1
				start, _ = _word_bounds(text, pos)
				_offset = start
			elif _piece > 0:
				_piece -= 1
				prev_text = _current_piece()
				pos = max(len(prev_text) - 1, 0)
				while pos > 0 and prev_text[pos].isspace():
					pos -= 1
				start, _ = _word_bounds(prev_text, pos)
				_offset = start
	elif unit in ("sentence", "paragraph"):
		spans = _spans_for_unit(text, unit)
		idx = _span_index_at(spans, _offset)
		if forward:
			if idx + 1 < len(spans):
				_offset = spans[idx + 1][0]
			elif _piece + 1 < len(_pieces):
				_piece += 1
				next_spans = _spans_for_unit(_current_piece(), unit)
				_offset = next_spans[0][0] if next_spans else 0
		else:
			if idx > 0:
				_offset = spans[idx - 1][0]
			elif _piece > 0:
				_piece -= 1
				prev_spans = _spans_for_unit(_current_piece(), unit)
				_offset = prev_spans[-1][0] if prev_spans else 0
	else:
		if forward:
			if _piece + 1 < len(_pieces):
				_piece += 1
				_offset = 0
		else:
			if _piece > 0:
				_piece -= 1
				_offset = 0

	_clamp()
	_last_report = report(unit)
	return _last_report


def report(unit="character"):
	"""What the review cursor is on, at the given unit, the way NVDA reports it."""
	global _last_report
	if not _pieces:
		return _l10n.tr("No text to review", "لا يوجد نص للمراجعة")
	_clamp()
	text = _current_piece()
	unit = str(unit)
	if unit == "word":
		start, end = _word_bounds(text, _offset)
		shown = text[start:end]
	elif unit == "line":
		shown = text
	elif unit in ("sentence", "paragraph"):
		spans = _spans_for_unit(text, unit)
		idx = _span_index_at(spans, _offset)
		start, end = spans[idx]
		shown = text[start:end].strip() or text
	elif unit == "character":
		shown = text[_offset] if text else ""
	else:
		shown = text
	_last_report = shown
	return shown


def report_current():
	"""NVDA's "current line in review": the whole piece the cursor sits in."""
	return report("line")
