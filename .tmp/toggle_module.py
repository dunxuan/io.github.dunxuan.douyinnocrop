import sqlite3
import sys

db = sys.argv[1]
enabled = int(sys.argv[2])
c = sqlite3.connect(db)
c.execute(
    "update modules_state set enabled=? where module_pkg_name='io.github.dunxuan.douyinnocrop'",
    (enabled,),
)
c.commit()
for row in c.execute(
    "select module_pkg_name, enabled from modules_state where module_pkg_name like '%dunxuan%detect%' or module_pkg_name='io.github.dunxuan.douyinnocrop'"
):
    print(row)
