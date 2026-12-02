import sqlite3
import sys

db = sys.argv[1] if len(sys.argv) > 1 else r'C:\Users\dunxuan\AppData\Local\Temp\modules_config.db'
c = sqlite3.connect(db)
tables = [r[0] for r in c.execute("select name from sqlite_master where type='table'")]
print('TABLES:', tables)
for t in tables:
    cols = [r[1] for r in c.execute('pragma table_info(%s)' % t)]
    n = c.execute('select count(*) from %s' % t).fetchone()[0]
    print('  %s: %d rows' % (t, n))
    print('    cols:', cols)
    if n and n < 40:
        for row in c.execute('select * from %s' % t):
            print('    ', row)
