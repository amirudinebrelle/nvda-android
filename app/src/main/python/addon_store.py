"""The add-on store, on NVDA's own endpoint and NVDA's own rules.

The endpoint is not invented: NVDA builds it in addonStore/network.py,
``_DEFAULT_BASE_URL = "https://addonStore.nvaccess.org"`` and
``_getAddonStoreURL(channel, lang, nvdaApiVersion) -> f"{base}/{lang}/{channel}/{apiVersion}.json"``.
This module builds the same URL from the same values, because NVDA's own network module cannot be
imported on this port: it pulls in requests, the store GUI models, and a sha256 helper our patched
utils/security.py does not carry.

What the catalog actually holds, per entry: addonId, displayName, description, publisher, channel,
addonVersionName, addonVersionNumber, minNVDAVersion, lastTestedVersion, sha256, URL, homepage,
license, sourceURL, submissionTime, and a large virusTotal scanResults blob. It holds no reviews,
no ratings and no download counts, so the port shows none of those rather than empty fields.

Compatibility is NVDA's rule (addonHandler/addonVersionCheck.py): the add-on must ask for no more
than this build provides (minNVDAVersion <= CURRENT) and must have been tested against at least
this build's compatibility floor (lastTestedVersion >= BACK_COMPAT_TO).
"""

import json
import os
import traceback

import _diag
import _l10n

BASE_URL = "https://addonStore.nvaccess.org"
"""addonStore/network.py:43"""

CHANNELS = ("stable", "beta", "dev")

LANGUAGES = ("ar", "en")
"""NVDA serves the catalog per language, with translated descriptions. Arabic where it exists,
English as the fallback NVDA itself uses when a language has no bundle."""


def _version_tuple(value):
	"""Turn {"major": 2026, "minor": 3, "patch": 0} into (2026, 3, 0)."""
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


def _format_version(value):
	year, major, minor = _version_tuple(value)
	if minor:
		return "%d.%d.%d" % (year, major, minor)
	return "%d.%d" % (year, major)


def catalog_url(channel="stable", lang="ar"):
	"""The catalog URL NVDA would fetch for this build."""
	import addonAPIVersion

	year, major, minor = addonAPIVersion.CURRENT
	return "%s/%s/%s/%d.%d.%d.json" % (BASE_URL, lang, channel, year, major, minor)


def current_versions():
	import addonAPIVersion

	return {
		"current": _format_version(addonAPIVersion.CURRENT),
		"backCompatTo": _format_version(addonAPIVersion.BACK_COMPAT_TO),
	}


def is_compatible(minVersion, lastTested):
	"""NVDA's own compatibility test, from the one helper both sides use."""
	import addon_manager

	return addon_manager.is_compatible(minVersion, lastTested)


def _incompatible_reason(entry):
	import addon_manager

	return addon_manager.incompatibility_reason(
		entry.get("minNVDAVersion"),
		entry.get("lastTestedVersion"),
	)


def _entry(raw, channel):
	"""One catalog entry, cut down to what the screen shows."""
	minVersion = raw.get("minNVDAVersion")
	lastTested = raw.get("lastTestedVersion")
	compatible = is_compatible(minVersion, lastTested)
	out = {
		"id": str(raw.get("addonId", "")),
		"name": str(raw.get("displayName") or raw.get("addonId") or ""),
		"summary": str(raw.get("description") or ""),
		"version": str(raw.get("addonVersionName") or ""),
		"versionNumber": list(_version_tuple(raw.get("addonVersionNumber"))),
		"publisher": str(raw.get("publisher") or ""),
		"channel": str(raw.get("channel") or channel or ""),
		"url": str(raw.get("URL") or ""),
		"sha256": str(raw.get("sha256") or ""),
		"homepage": str(raw.get("homepage") or ""),
		"sourceUrl": str(raw.get("sourceURL") or ""),
		"license": str(raw.get("license") or ""),
		"minVersion": _format_version(minVersion),
		"lastTested": _format_version(lastTested),
		"compatible": compatible,
	}
	if not compatible:
		out["reason"] = _incompatible_reason(raw)
	return out


def parse_catalog(text, channel=None, includeIncompatible=False):
	"""Parse one catalog file into the rows the screen shows, newest version per add-on."""
	try:
		raw = json.loads(text)
	except Exception:
		_diag.log("store: catalog is not JSON: " + traceback.format_exc())
		return {"addons": [], "error": "catalog not readable"}
	if not isinstance(raw, list):
		return {"addons": [], "error": "catalog not a list"}
	byId = {}
	skipped = 0
	for item in raw:
		if not isinstance(item, dict):
			continue
		entry = _entry(item, channel)
		if not entry["id"] or not entry["url"]:
			skipped += 1
			continue
		if not includeIncompatible and not entry["compatible"]:
			skipped += 1
			continue
		previous = byId.get(entry["id"])
		if previous is None or _version_tuple(item.get("addonVersionNumber")) > _version_tuple(
			previous["_number"],
		):
			entry["_number"] = item.get("addonVersionNumber")
			byId[entry["id"]] = entry
	addons = sorted(byId.values(), key=lambda row: (row["name"] or "").casefold())
	for row in addons:
		row.pop("_number", None)
	return {
		"addons": addons,
		"count": len(addons),
		"skipped": skipped,
		"versions": current_versions(),
	}


def parse_catalog_json(text, channel=None, includeIncompatible=False):
	return json.dumps(parse_catalog(text, channel, includeIncompatible), ensure_ascii=False)


# --- the four tabs -------------------------------------------------------


def _read_document(text):
	"""One JSON document from the screen, or None when it is not readable."""
	try:
		value = json.loads(text or "{}")
	except Exception:
		_diag.log("store: tabs input is not JSON: " + traceback.format_exc())
		return None
	return value if isinstance(value, dict) else None


def _addon_list(document):
	"""The add-on list inside one document; None when the document reports a failure."""
	if not isinstance(document, dict) or document.get("error"):
		return None
	rows = document.get("addons")
	return rows if isinstance(rows, list) else None


def _manifest_version(value):
	"""A side-loaded add-on's version as a comparable tuple, or None.

	NVDA compares the catalog's numeric version with the manifest's version string through
	MajorMinorPatch (addonStore/models/version.py), which accepts two or three numbers.
	Anything else cannot be compared and is not called an update.
	"""
	parts = str(value or "").split(".")
	if len(parts) < 2 or len(parts) > 3:
		return None
	try:
		numbers = [int(part) for part in parts]
	except ValueError:
		return None
	return tuple(numbers + [0] * (3 - len(numbers)))


def _installed_row(addon):
	"""One installed add-on, cut down to the fields the four tabs show."""
	return {
		"id": str(addon.get("id") or addon.get("name") or ""),
		"displayName": str(addon.get("summary") or addon.get("name") or addon.get("id") or ""),
		"summary": str(addon.get("summary") or ""),
		"version": str(addon.get("version") or ""),
		"publisher": str(addon.get("author") or ""),
		"enabled": bool(addon.get("enabled", False)),
		"pending": bool(addon.get("pending", False)),
		"compatible": bool(addon.get("compatible", False)),
		"reason": str(addon.get("reason") or ""),
		"channel": "",
		"homepage": "",
		"url": "",
		"sha256": "",
		"installed": True,
		"update": False,
		"catalogVersion": "",
	}


def _catalog_row(entry):
	"""One catalog entry, cut down to the fields the four tabs show."""
	return {
		"id": str(entry.get("id") or ""),
		"displayName": str(entry.get("name") or entry.get("id") or ""),
		"summary": str(entry.get("summary") or ""),
		"version": str(entry.get("version") or ""),
		"publisher": str(entry.get("publisher") or ""),
		"enabled": False,
		"pending": False,
		"compatible": bool(entry.get("compatible", False)),
		"reason": str(entry.get("reason") or ""),
		"channel": str(entry.get("channel") or ""),
		"homepage": str(entry.get("homepage") or ""),
		"url": str(entry.get("url") or ""),
		"sha256": str(entry.get("sha256") or ""),
		"installed": False,
		"update": False,
		"catalogVersion": "",
	}


def _sort_key(row):
	return (row.get("displayName") or row.get("id") or "").casefold()


def build_tabs(installed, catalog):
	"""The four tabs, from the installed list and the catalog, matched by add-on id.

	Installed is every add-on on disk; an incompatible one keeps its reason there and is also
	listed in the incompatible tab. Updatable is an installed add-on whose installed version
	compares lower than the compatible catalog version. Available is a compatible catalog
	entry that is not installed at all. When the catalog is missing nothing is invented: the
	installed tabs still fill and the other two stay empty.
	"""
	installed_rows = []
	for addon in installed or []:
		if not isinstance(addon, dict):
			continue
		row = _installed_row(addon)
		if row["id"]:
			installed_rows.append(row)

	catalog_rows = {}
	catalog_numbers = {}
	for entry in catalog or []:
		if not isinstance(entry, dict):
			continue
		row = _catalog_row(entry)
		if not row["id"]:
			continue
		catalog_rows[row["id"]] = row
		catalog_numbers[row["id"]] = _version_tuple(entry.get("versionNumber"))

	installed_ids = set()
	for row in installed_rows:
		installed_ids.add(row["id"])
		entry = catalog_rows.get(row["id"])
		if entry is None:
			continue
		row["publisher"] = row["publisher"] or entry["publisher"]
		row["channel"] = entry["channel"]
		row["homepage"] = entry["homepage"]
		row["catalogVersion"] = entry["version"]
		if not entry["compatible"]:
			continue
		installed_version = _manifest_version(row["version"])
		if installed_version is None:
			continue
		if catalog_numbers.get(row["id"], (0, 0, 0)) > installed_version:
			row["update"] = True
			row["url"] = entry["url"]
			row["sha256"] = entry["sha256"]

	installed_rows.sort(key=_sort_key)
	available = [
		row
		for addon_id, row in catalog_rows.items()
		if row["compatible"] and addon_id not in installed_ids
	]
	available.sort(key=_sort_key)
	updatable = [row for row in installed_rows if row["update"]]
	incompatible = [row for row in installed_rows if not row["compatible"]]
	tabs = {
		"installed": installed_rows,
		"updatable": updatable,
		"available": available,
		"incompatible": incompatible,
	}
	return {
		"tabs": tabs,
		"counts": {key: len(rows) for key, rows in tabs.items()},
		"versions": current_versions(),
	}


def store_tabs(installed_json, catalog_json):
	"""The four tabs from the two JSON documents the screen already holds."""
	installed = _addon_list(_read_document(installed_json))
	catalog = _addon_list(_read_document(catalog_json))
	errors = []
	if installed is None:
		errors.append("installed add-ons not readable")
	if catalog is None:
		errors.append("catalog not readable")
	result = build_tabs(installed or [], catalog or [])
	if errors:
		result["error"] = " ".join(errors)
	return result


def store_tabs_json(installed_json, catalog_json):
	return json.dumps(store_tabs(installed_json, catalog_json), ensure_ascii=False)


# --- installing a downloaded add-on -------------------------------------


def _sha256(path):
	import hashlib

	digest = hashlib.sha256()
	with open(path, "rb") as handle:
		for block in iter(lambda: handle.read(131072), b""):
			digest.update(block)
	return digest.hexdigest()


def install_downloaded(path, expectedSha256=""):
	"""Install a catalog download, after checking the checksum the catalog gave us.

	NVDA does the same check in addonStore/network.py (_checkChecksum) before it lets a download
	become an add-on, so a corrupted or substituted file never reaches addonHandler.
	"""
	import addon_manager

	try:
		if not path or not str(path):
			return _l10n.tr("No file to install", "لا يوجد ملف للتنصيب")
		expected = str(expectedSha256 or "").strip().casefold()
		if expected:
			actual = _sha256(path).casefold()
			if actual != expected:
				_diag.log("store: checksum mismatch %s != %s" % (actual, expected))
				return _l10n.tr(
					"Downloaded file did not match the catalog checksum and was not installed",
					"الملف الذي نُزّل لا يطابق البصمة التي يعطيها المتجر، فلم يُنصَّب",
				)
		return addon_manager.install(path)
	except Exception:
		_diag.log("store: install failed: " + traceback.format_exc())
		return _l10n.tr("Installation failed, see diagnostic report", "فشل التنصيب، انظر تقرير التشخيص")


# --- the pre-install dialog ---------------------------------------------


def read_manifest(path):
	"""The add-on's own details, for the dialog NVDA shows before anything is installed.

	Read from the package's manifest.ini, which is the same file addonHandler reads, and in the
	same order NVDA's install dialog presents it.
	"""
	try:
		import configparser
		import zipfile

		if not path or not os.path.isfile(str(path)):
			return json.dumps({"ok": False, "error": _l10n.tr("File not found", "الملف غير موجود")})
		with zipfile.ZipFile(str(path)) as package:
			try:
				raw = package.read("manifest.ini")
			except KeyError:
				return json.dumps({
					"ok": False,
					"error": _l10n.tr(
						"This file does not contain manifest.ini and is not an NVDA add-on package",
						"هذا الملف لا يحتوي manifest.ini، فليس حزمة إضافة NVDA",
					),
				})
		# NVDA's manifest.ini has no section header, just key = value lines, so a section is
		# supplied here rather than parsing it as a sectioned file.
		parser = configparser.ConfigParser(interpolation=None)
		parser.read_string("[addon]\n" + raw.decode("utf-8", "replace"))
		section = parser["addon"]

		def value(key):
			"""One manifest value, without the quotes some packages wrap around it.

			NVDA reads manifests with configobj, which drops a surrounding quote pair; some
			add-ons are packaged with quoted values, and the dialog should show the name, not
			the quotes.
			"""
			raw = str(section.get(key, "")).strip()
			if len(raw) >= 2 and raw[0] == raw[-1] and raw[0] in ("\"", "'"):
				raw = raw[1:-1]
			return raw

		out = {
			"ok": True,
			"name": value("name"),
			"summary": value("summary"),
			"version": value("version"),
			"author": value("author"),
			"description": value("description"),
			"minimumNVDAVersion": value("minimumNVDAVersion"),
			"lastTestedNVDAVersion": value("lastTestedNVDAVersion"),
		}
		return json.dumps(out, ensure_ascii=False)
	except Exception:
		_diag.log("manifest read failed: " + traceback.format_exc())
		return json.dumps({"ok": False, "error": _l10n.tr("Could not read add-on manifest", "تعذّرت قراءة بيانات الإضافة")})

