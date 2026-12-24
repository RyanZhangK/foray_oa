#!/usr/bin/env python3
"""Run a t5 regression script with its fixed fixture dates re-anchored to the
current execution week (see lib.date_map). Also fixes the local import path."""
import os, re, sys
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from lib import date_map

path = sys.argv[1]
with open(path, encoding="utf-8") as f:
    src = f.read()
src = re.sub(r"sys\.path\.insert\(0, '[^']*(?:verify-t5|qa/api)'\)", "sys.path.insert(0, %r)" % HERE, src)
# Single pass: a mapped value must never be re-matched as another key. With the
# current week's mapping, e.g. 2026-12-14 -> W and 2026-12-21 -> W+7; chained
# str.replace would turn 2026-12-14 into W+7 (or further) and shift every week.
dates = date_map()
pattern = re.compile("|".join(re.escape(k) for k in sorted(dates, key=len, reverse=True)))
src = pattern.sub(lambda m: dates[m.group(0)], src)
sys.argv = [path] + sys.argv[2:]
g = {"__file__": path, "__name__": "__main__", "__package__": None, "os": os}
exec(compile(src, path, "exec"), g)
