import sqlite3
import sys

db = sys.argv[1]
c = sqlite3.connect(db)

print('=== modules (apk_path) for our module ===')
for pkg, path in c.execute("select module_pkg_name, apk_path from modules where module_pkg_name like '%dunxuan%' or module_pkg_name like '%doufit%' or module_pkg_name like '%douyin%'"):
    print(' ', pkg, '->', path)

print()
print('=== scope for our module ===')
for row in c.execute("select * from scope where module_pkg_name like '%dunxuan%' or module_pkg_name like '%doufit%'"):
    print(' ', row)

print()
print('=== module_configs for our module ===')
for row in c.execute("select * from module_configs where module_pkg_name like '%dunxuan%' or module_pkg_name like '%doufit%'"):
    print(' ', row)
