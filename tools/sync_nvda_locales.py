#!/usr/bin/env python3
"""Sync and compile NVDA locale files from upstream NVDA into the Android app.

Copies symbols.dic, characterDescriptions.dic, and gestures.ini for every locale,
compiles LC_MESSAGES/nvda.po (or NVDA.po) into binary LC_MESSAGES/nvda.mo using msgfmt,
and removes raw .po files from the bundled Python tree so APK size stays compact.
"""

from __future__ import annotations

import argparse
import os
import shutil
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DEFAULT_TARGET = os.path.join(ROOT, "app", "src", "main", "python", "locale")
DEFAULT_SOURCE = os.path.abspath(os.path.join(ROOT, "..", "nvda", "source", "locale"))
DICT_AND_INI_FILES = ("symbols.dic", "characterDescriptions.dic", "gestures.ini")


def sync_locales(source_dir: str, target_dir: str) -> tuple[int, int, int]:
	if not os.path.isdir(source_dir):
		raise FileNotFoundError(f"Upstream locale directory not found: {source_dir}")
	msgfmt = shutil.which("msgfmt")
	if not msgfmt:
		raise RuntimeError("msgfmt executable not found in PATH")

	os.makedirs(target_dir, exist_ok=True)
	locales = sorted(
		entry
		for entry in os.listdir(source_dir)
		if os.path.isdir(os.path.join(source_dir, entry))
	)
	compiled_count = 0
	copied_extras = 0
	failed = []

	for lc in locales:
		src_lc = os.path.join(source_dir, lc)
		dst_lc = os.path.join(target_dir, lc)
		os.makedirs(dst_lc, exist_ok=True)

		for filename in DICT_AND_INI_FILES:
			src_file = os.path.join(src_lc, filename)
			if os.path.isfile(src_file):
				shutil.copy2(src_file, os.path.join(dst_lc, filename))
				copied_extras += 1

		src_lc_msg = os.path.join(src_lc, "LC_MESSAGES")
		po_path = None
		if os.path.isdir(src_lc_msg):
			for candidate in ("nvda.po", "NVDA.po"):
				path = os.path.join(src_lc_msg, candidate)
				if os.path.isfile(path):
					po_path = path
					break

		dst_lc_msg = os.path.join(dst_lc, "LC_MESSAGES")
		if po_path:
			os.makedirs(dst_lc_msg, exist_ok=True)
			mo_path = os.path.join(dst_lc_msg, "nvda.mo")
			res = subprocess.run(
				[msgfmt, "-o", mo_path, po_path],
				capture_output=True,
				text=True,
				check=False,
			)
			if res.returncode != 0:
				failed.append(f"{lc}: {res.stderr.strip()}")
			else:
				compiled_count += 1
			for stale in ("nvda.po", "NVDA.po"):
				stale_path = os.path.join(dst_lc_msg, stale)
				if os.path.isfile(stale_path):
					os.remove(stale_path)

	if failed:
		raise RuntimeError("msgfmt failed:\n" + "\n".join(failed))

	return len(locales), compiled_count, copied_extras


def main() -> int:
	parser = argparse.ArgumentParser(description=__doc__)
	parser.add_argument(
		"--source",
		default=os.environ.get("NVDA_LOCALE_SOURCE", DEFAULT_SOURCE),
		help="Path to upstream NVDA source/locale directory",
	)
	parser.add_argument(
		"--target",
		default=DEFAULT_TARGET,
		help="Path to Android python/locale target directory",
	)
	args = parser.parse_args()
	locales, mo_count, extras = sync_locales(args.source, args.target)
	print(f"Synced {locales} locales: {mo_count} compiled nvda.mo, {extras} dic/ini files.")
	return 0


if __name__ == "__main__":
	sys.exit(main())
