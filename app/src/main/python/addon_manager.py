"""NVDA's add-on manager, for this port.

It uses NVDA's own addonHandler: the bundle reader, the manifest validation, the install task
runner, the enable/disable state machine and the removal path. What this file adds is the phone
side: a flat list for the screen, a single install entry point that takes a file the user picked,
and an honest answer about when a change takes effect.
"""

import json
import os
import shutil
import tempfile
import traceback
import zipfile

import _diag
import _l10n

_initialised = False


def _handler():
	"""NVDA's addonHandler, with the add-on directory scanned once.

	addonHandler.initialize() also runs NVDA's add-on store cleanup, which needs parts of the
	store that do not exist on Android, so the scan is done directly instead.
	"""
	global _initialised
	import addonHandler

	if not _initialised:
		try:
			list(addonHandler.getAvailableAddons(refresh=True))
		except Exception:
			_diag.log("add-on scan failed: " + traceback.format_exc())
		_initialised = True
	return addonHandler


def _refresh():
	"""Re-scan the add-on directory so the next list shows what is on disk now."""
	try:
		import addonHandler

		list(addonHandler.getAvailableAddons(refresh=True))
	except Exception:
		_diag.log("add-on refresh failed: " + traceback.format_exc())


def _api_tuple(value):
	"""One add-on API version as (year, major, minor).

	An installed add-on hands us the tuple NVDA's manifest type produced; the store catalog
	hands us ``{"major": .., "minor": .., "patch": ..}``. Both shapes are read here so the
	same compatibility rule serves both.
	"""
	if isinstance(value, dict):
		return (
			int(value.get("major", 0)),
			int(value.get("minor", 0)),
			int(value.get("patch", 0)),
		)
	if isinstance(value, (list, tuple)):
		parts = [int(part) for part in value] + [0, 0, 0]
		return (parts[0], parts[1], parts[2])
	return (0, 0, 0)


def _format_api_version(value):
	year, major, minor = _api_tuple(value)
	if minor:
		return "%d.%d.%d" % (year, major, minor)
	return "%d.%d" % (year, major)


def is_compatible(minVersion, lastTested):
	"""NVDA's compatibility rule (addonHandler/addonVersionCheck.py), in one place.

	The add-on must ask for no more than this build provides (minimum <= current) and must
	have been tested against at least this build's compatibility floor
	(lastTested >= BACK_COMPAT_TO).
	"""
	import addonAPIVersion

	return (
		_api_tuple(minVersion) <= tuple(addonAPIVersion.CURRENT)
		and _api_tuple(lastTested) >= tuple(addonAPIVersion.BACK_COMPAT_TO)
	)


def incompatibility_reason(minVersion, lastTested):
	"""Why the rule above fails, in the same words the store catalog uses."""
	import addonAPIVersion

	if _api_tuple(minVersion) > tuple(addonAPIVersion.CURRENT):
		return _l10n.tr(
			"Requires newer NVDA version (%s or later)",
			"يحتاج نسخة NVDA أحدث (%s أو ما بعده)",
		) % _format_api_version(minVersion)
	if _api_tuple(lastTested) < tuple(addonAPIVersion.BACK_COMPAT_TO):
		return _l10n.tr(
			"Last tested on NVDA %s; this build requires %s or later",
			"آخر اختبار له كان على NVDA %s، وهذا البناء يتطلب %s أو أحدث",
		) % (
			_format_api_version(lastTested),
			_format_api_version(addonAPIVersion.BACK_COMPAT_TO),
		)
	return _l10n.tr("Incompatible", "غير متوافقة")


def _describe(addon):
	manifest = addon.manifest
	name = addon.name
	minimum = manifest.get("minimumNVDAVersion")
	lastTested = manifest.get("lastTestedNVDAVersion")
	try:
		compatible = is_compatible(minimum, lastTested)
		reason = "" if compatible else incompatibility_reason(minimum, lastTested)
	except Exception:
		# A manifest field that cannot be read must not become a silent "compatible".
		compatible = False
		reason = _l10n.tr("Incompatible", "غير متوافقة")
		_diag.log("add-on compatibility check failed: " + traceback.format_exc())
	try:
		# Windows-only hooks and GUI work cannot run here; say so per add-on.
		needs = []
		path = addon.path
		if os.path.isdir(os.path.join(path, "globalPlugins")):
			needs.append("globalPlugins")
		if os.path.isdir(os.path.join(path, "appModules")):
			needs.append("appModules")
		if os.path.isdir(os.path.join(path, "synthDrivers")):
			needs.append("synthDrivers")
	except Exception:
		needs = []
	return {
		"id": name,
		"name": manifest.get("name", name),
		"summary": manifest.get("summary", ""),
		"description": manifest.get("description") or "",
		"author": manifest.get("author") or "",
		"version": manifest.get("version", ""),
		"enabled": bool(addon.isEnabled),
		"pending": bool(addon.isPendingInstall or addon.isPendingRemove),
		"compatible": compatible,
		"reason": reason,
		"minVersion": _format_api_version(minimum),
		"lastTested": _format_api_version(lastTested),
		"parts": needs,
	}


def list_addons():
	try:
		handler = _handler()
		# refresh=True: an add-on installed from the store lands on disk after the last scan, and
		# without a refresh the list kept showing nothing at all.
		addons = [_describe(addon) for addon in handler.getAvailableAddons(refresh=True)]
		addons.sort(key=lambda item: item["summary"] or item["name"])
		import reader

		errors = reader.get_addon_errors()
		if errors:
			# A plugin that failed to import must never be swallowed: it is attached to the add-on
			# row it belongs to, so the screen says it next to the add-on instead of staying silent.
			for entry in addons:
				for failure in errors:
					if failure.get("name") and failure["name"] in (entry.get("name"), entry.get("summary")):
						# One short line on screen; the whole traceback is in the log.
						lastLine = (failure.get("error") or "").strip().splitlines()
						unknown_err = _l10n.tr("unknown error", "خطأ غير معروف")
						prefix = _l10n.tr(", failed to load plugin: ", "، تعذّر تحميل مكوّنه: ")
						entry["state"] = (entry.get("state", "") or "") + prefix + (
							lastLine[-1] if lastLine else unknown_err
						)
		return json.dumps({"addons": addons, "errors": errors})
	except Exception:
		_diag.log("list_addons failed: " + traceback.format_exc())
		return json.dumps({"addons": [], "error": traceback.format_exc()})


def install(path):
	"""Install an .nvda-addon file the user picked. Returns "ok" or a sentence to say."""
	import addonHandler

	try:
		handler = _handler()
		path = str(path)
		if not os.path.isfile(path):
			return _l10n.tr("File not found", "الملف غير موجود")
		# NVDA's bundle reader wants an unpacked add-on directory, so the package is unpacked here
		# first, exactly as NVDA's own dialog does before calling it.
		unpacked = tempfile.mkdtemp(prefix="nvda-addon-")
		with zipfile.ZipFile(path) as package:
			package.extractall(unpacked)
		if not os.path.isfile(os.path.join(unpacked, "manifest.ini")):
			shutil.rmtree(unpacked, ignore_errors=True)
			return _l10n.tr(
				"This file does not contain manifest.ini and is not an NVDA add-on package",
				"هذا الملف لا يحتوي manifest.ini، فليس حزمة إضافة NVDA",
			)
		try:
			bundle = handler.createAddonBundleFromPath(unpacked)
			if bundle is None:
				return _l10n.tr("This is not an NVDA add-on file", "هذا ليس ملف إضافة NVDA")
			# An update replaces the installed copy. NVDA finishes that on its next start by
			# removing the old bundle and then completing the pending install; there is no NVDA
			# restart here, so both steps run now, in that order. A fresh install finds nothing.
			previous = _find(bundle.manifest.get("name", ""))
			addon = handler.installAddonBundle(bundle)
			if addon is None:
				return _l10n.tr("Add-on installation failed, see diagnostic report", "فشل تثبيت الإضافة، انظر تقرير التشخيص")
			# His path first: a bundle whose own install task failed is not installed, and an update
			# goes through NVDA's own remove-then-complete sequence.
			problems = getattr(bundle, "_installExceptions", None) or []
			if problems:
				return _l10n.tr("Invalid add-on: ", "الإضافة غير صالحة: ") + str(problems[0])
			if previous is not None and previous.path != addon.path:
				previous.requestRemove()
				previous.completeRemove(runUninstallTask=True)
			completed = addon.completeInstall()
			if completed is None:
				# The old copy can still block the move (the pending folder stays behind). Clear that
				# one add-on's folder once and retry, and never report success for a pending install.
				_diag.log("add-on %s: replacing the installed copy with the new version" % addon.name)
				try:
					if os.path.isdir(addon.installPath):
						shutil.rmtree(addon.installPath)
				except Exception:
					_diag.log("add-on %s: could not clear the old copy: %s" % (addon.name, traceback.format_exc()))
				completed = addon.completeInstall()
			if completed is None:
				_diag.log("add-on %s: install did not complete" % addon.name)
				return _l10n.tr(
					"Add-on installation did not complete; old version was not replaced. See diagnostic report",
					"لم يكتمل تثبيت الإضافة، ولم تُستبدل النسخة القديمة. انظر تقرير التشخيص",
				)
			# completeInstall clears the pending-install flag but does not write it, so without this
			# the next boot would read a stale pending install from the state file.
			try:
				handler.state.save()
			except Exception:
				_diag.log("state save after install failed: " + traceback.format_exc())
			_refresh()
			_diag.log("add-on installed: " + addon.name)
			reload_plugins()
			return "ok"
		finally:
			shutil.rmtree(unpacked, ignore_errors=True)
	except addonHandler.AddonError as invalid:
		_diag.log("add-on manifest rejected: " + str(invalid))
		return _l10n.tr("Invalid add-on manifest: ", "بيانات الإضافة غير صالحة: ") + str(invalid)
	except Exception:
		_diag.log("install failed: " + traceback.format_exc())
		return _l10n.tr("Installation failed, see diagnostic report", "فشل التثبيت، انظر تقرير التشخيص")


def _find(name):
	handler = _handler()
	for addon in handler.getAvailableAddons():
		if addon.name == name or addon.manifest.get("name") == name:
			return addon
	return None


def set_enabled(name, enabled):
	try:
		handler = _handler()
		addon = _find(str(name))
		if addon is None:
			return _l10n.tr("Add-on not found", "الإضافة غير موجودة")
		want = bool(enabled)
		# NVDA's Addon has one method for both states: enable(True) / enable(False).
		addon.enable(want)
		try:
			handler.state.save()
		except Exception:
			_diag.log("state save after enable failed: " + traceback.format_exc())
		_refresh()
		if want:
			reload_plugins()
		_diag.log("add-on " + str(name) + " enabled=" + str(want))
		return "ok"
	except Exception:
		_diag.log("set_enabled failed: " + traceback.format_exc())
		return _l10n.tr("Could not change add-on state, see diagnostic report", "تعذّر التغيير، انظر تقرير التشخيص")


def remove(name):
	try:
		addon = _find(str(name))
		if addon is None:
			return _l10n.tr("Add-on not found", "الإضافة غير موجودة")
		addon.requestRemove()
		try:
			addon.completeRemove(runUninstallTask=True)
		except Exception:
			_diag.log("remove pending until restart: " + traceback.format_exc())
		_refresh()
		_diag.log("add-on " + str(name) + " removed")
		return "ok"
	except Exception:
		_diag.log("remove failed: " + traceback.format_exc())
		return _l10n.tr("Could not remove add-on, see diagnostic report", "تعذّر الحذف، انظر تقرير التشخيص")


def reload_plugins():
	"""Load the add-ons that are on disk now, without waiting for a restart.

	An add-on installed from the store landed on disk after the last scan, so its global plugin was
	never loaded and its Tools item never existed. NVDA asks for a restart; on a phone a restart
	means turning the reader off in system settings, which is where the add-ons looked dead. Only
	the add-ons that are not running yet are started, so the ones that already work are left alone.
	"""
	try:
		import importlib

		import addonHandler
		import globalPluginHandler
		import globalPlugins
		# A freshly installed add-on is not marked as running yet, and NVDA only puts running
		# add-ons on the package path, so the new one has to be marked and added here.
		for addon in addonHandler.getAvailableAddons(refresh=True):
			if getattr(addon, "isDisabled", False) or not getattr(addon, "isRunning", False):
				continue
			try:
				addon.addToPackagePath(globalPlugins)
			except Exception:
				_diag.log("add-on %s: package path failed: %s" % (addon.name, traceback.format_exc()))
		importlib.invalidate_caches()

		running = {type(plugin) for plugin in globalPluginHandler.runningPlugins}
		started = 0
		for pluginClass in globalPluginHandler.listPlugins():
			if pluginClass in running:
				continue
			try:
				globalPluginHandler.runningPlugins.add(pluginClass())
				started += 1
			except Exception:
				_diag.log(
					"add-on plugin %s failed to start: %s" % (getattr(pluginClass, "__module__", pluginClass), traceback.format_exc()),
				)
		_diag.log("add-ons reloaded from disk: %d started" % started)
	except Exception:
		_diag.log("plugin reload failed: " + traceback.format_exc())
	try:
		import reader

		reader._collect_addon_errors()
	except Exception:
		pass


def restart_note():
	"""What the screen tells the user about when a change takes effect."""
	return _l10n.tr(
		"The add-on works immediately without restarting the screen reader.",
		"الإضافة تعمل مباشرة، دون إعادة تشغيل قارئ الشاشة.",
	)
