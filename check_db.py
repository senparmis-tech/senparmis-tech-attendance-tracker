import sqlite3, sys

path = sys.argv[1]
db = sqlite3.connect(f"file:{path}?mode=ro", uri=True)
print("user_version:", db.execute("PRAGMA user_version").fetchone()[0])
print("has login_attempts:", bool(db.execute(
    "SELECT 1 FROM sqlite_master WHERE name='login_attempts'").fetchone()))
print("sessions columns:", [r[1] for r in db.execute("PRAGMA table_info(sessions)")])