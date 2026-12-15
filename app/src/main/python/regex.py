"""Android stand-in for the third-party regex module.

The real module is a C extension, and building it needs a build-time Python on
the machine doing the build, which a phone does not have. Everything NVDA uses
from it also exists in the standard library's re module, so this forwards there.
"""

import re
from re import *  # noqa: F401,F403
from re import Pattern, Match, error, compile, escape, purge  # noqa: F401

# The real module's flag that switches on its newer syntax; re has no equivalent.
VERSION0 = 0
VERSION1 = 0
