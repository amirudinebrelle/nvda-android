"""بديل أندرويد لـ blockAction: مش محتاجين حجب أوامر على أندرويد."""

import enum


class Context(enum.IntFlag):
	SECURE_MODE = 1
	MODAL = 2
	GLOBAL = 4


def when(context):
	def decorator(func):
		return func

	return decorator


def onlyWhen(context):
	return when(context)
