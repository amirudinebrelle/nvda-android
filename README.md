Talking Eye NVDA — a port of NVDA to Android (unfinished)
====================================================
(Arabic version: README.ar.md)

What this is, in two lines: a screen reader for Android, built by putting NVDA 2026.3.2 inside an
embedded Python and replacing everything Windows-specific with an Android equivalent. It works and
it is usable, and it is not finished.

Status you must know before you build it
----------------------------------------
- This is an unfinished port. What is here is what one person was able to port.
- It has only ever been built and run on two Galaxy A14 phones, on Android 13 and Android 15.
  Nobody has built it anywhere else. The first build on your machine may need small fixes in the
  native library paths and the Gradle settings, and that is expected, not your mistake.
- Nobody is maintaining it. No one is obliged to answer an issue, fix a bug or accept a change.

How to build it
---------------
Open the project in Android Studio or in on-device Android tooling, then build the app module.
Toolchain it was written against: AGP 9.3.1, Gradle 9.6.1, Kotlin 2.3.21, Chaquopy 17.2.0 with
Python 3.13, compileSdk 36, minSdk 26, and the arm64-v8a architecture only. No NDK and no CMake are
needed: the eSpeak NG library is already in app/src/main/jniLibs/arm64-v8a and its data is already
in app/src/main/assets/espeak-ng-data.
There is no signing key here. A release build needs your own; without a release.properties file the
build is a debug build.
After installing, enable the app as a screen reader in the phone's accessibility settings.

What works today
----------------
- A complete touch screen reader: touch exploration, focus that follows the finger, and gestures it
  does not use are passed through to the system instead of being swallowed.
- 58 commands, every one of them assignable to a gesture.
- Continuous reading with a real stop, caret and selection announcements, and a review cursor with
  three modes.
- Five reading and reporting commands: current focus, clipboard, copy last spoken, current line,
  current selection.
- The add-on manager and the add-on store: install, update, disable, enable, remove, and an
  add-on's own item appearing in the NVDA menu's Tools submenu.
- NVDA's settings window with its 21 categories in NVDA's order, with the Speech and Keyboard
  panels working and the rest listed honestly.
- A log file inside the app's private storage, and an explicit «تصدير السجل» item that copies it to
  the Download folder when the user asks for it.

What does not work, and is not here
-----------------------------------
- Braille. There is no display transport and no braille output path.
- Browse mode and web navigation.
- Document formatting and document navigation.
- Reporting the formatting of the focused element: headings, links and lists are not announced, and
  links in particular cannot be detected reliably from Android's accessibility API.
- Add-ons whose work depends on Windows interfaces: they install and appear, and the part that needs
  a Windows interface does nothing. A synthesizer add-on cannot work at all: Windows synthesizers
  need a DLL loaded through NVDA's Windows helper, most open Windows dialogs, some use COM, and none
  of that exists here.
- Only two voices exist: the bundled eSpeak NG, and the phone's own text-to-speech engine.
- Object presentation, configuration profiles, remote access, math, the magnifier and input help.
- In the settings window, every category that says «لم يُنقل بعد» is exactly one of the unported
  ones above. Nothing there is a fake control.
- On Android 13 and older, TalkBack's back-and-forth two-direction gestures cannot be recognised,
  because Android only gives an app the raw touch stream from Android 14 onwards.

Licences
--------
- The code taken from NVDA is under the GNU GPL version 2, with NV Access and its authors credited.
- The eSpeak NG engine and its data are under the GNU GPL version 3, from nvaccess/espeak-ng at
  commit 3fa99a2dae33a7c61265d411c11eaf109ae69676, dated 2026-10-28, which is the exact version of
  both the library and the data shipped here. Upstream: https://github.com/nvaccess/espeak-ng
- The Kotlin application and the compatibility layer are under the same GPL v2 terms.
- Full texts and the notice are in LICENCES/: GPL-2.0.txt, GPL-3.0.txt, COPYING.APACHE.txt and
  NOTICE.txt. Redistribution and modification stay under the same licences.

If you continue this work
-------------------------
Take it, change it, publish it. Keep the licences and the notice with it, and say plainly what is
finished and what is not, because the next blind user deserves to know before installing it.
