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
for old, new in sorted(date_map().items(), key=lambda x: -len(x[0])):
    src = src.replace(old, new)
sys.argv = [path] + sys.argv[2:]
g = {"__file__": path, "__name__": "__main__", "__package__": None, "os": os}
exec(compile(src, path, "exec"), g)
