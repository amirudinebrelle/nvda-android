"""Android replacement for the Windows Uniscribe module.

NVDA only needs character-boundary splitting from it, so we do that here with
the standard library instead of the Windows API.
"""

import unicodedata

_ZWJ = "\u200d"

# Ranges of code points that always stay with the character before them.
_EXTEND_RANGES = (
	(0x0300, 0x036F),  # combining diacritical marks
	(0x0483, 0x0489),
	(0x0591, 0x05BD),  # Hebrew points
	(0x0610, 0x061A),
	(0x064B, 0x065F),  # Arabic harakat
	(0x0670, 0x0670),
	(0x06D6, 0x06DC),
	(0x06DF, 0x06E4),
	(0x06E7, 0x06E8),
	(0x06EA, 0x06ED),
	(0x0711, 0x0711),
	(0x0730, 0x074A),
	(0x07A6, 0x07B0),
	(0x0900, 0x0903),
	(0x093A, 0x094F),
	(0x0951, 0x0957),
	(0x0E31, 0x0E31),
	(0x0E34, 0x0E3A),
	(0x0E47, 0x0E4E),
	(0x1AB0, 0x1AFF),
	(0x1DC0, 0x1DFF),
	(0x200C, 0x200D),  # zero width non-joiner and joiner
	(0x20D0, 0x20F0),
	(0xFE00, 0xFE0F),  # variation selectors
	(0xFE20, 0xFE2F),
	(0x1F3FB, 0x1F3FF),  # skin tone modifiers
	(0xE0020, 0xE007F),  # emoji tag sequences
	(0xE0100, 0xE01EF),  # variation selectors supplement
)


def _isExtend(ch: str) -> bool:
	"""Whether ch attaches to the character before it instead of starting a new one."""
	codePoint = ord(ch)
	for low, high in _EXTEND_RANGES:
		if low <= codePoint <= high:
			return True
	return unicodedata.combining(ch) != 0


def _isRegionalIndicator(ch: str) -> bool:
	codePoint = ord(ch)
	return 0x1F1E6 <= codePoint <= 0x1F1FF


def splitAtCharacterBoundaries(text: str):
	"""Split text into user-perceived characters: base letters, combining marks, emoji sequences."""
	if not text:
		return
	buffer = ""
	joinNext = False
	previousWasRegional = False
	for ch in text:
		if not buffer:
			buffer = ch
			joinNext = ch == _ZWJ
			previousWasRegional = _isRegionalIndicator(ch)
			continue
		isRegional = _isRegionalIndicator(ch)
		joins = joinNext or _isExtend(ch) or (previousWasRegional and isRegional)
		if joins:
			buffer += ch
		else:
			yield buffer
			buffer = ch
		joinNext = ch == _ZWJ
		previousWasRegional = isRegional and not joins
	if buffer:
		yield buffer
