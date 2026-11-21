# -*- coding: utf-8 -*-
# WSL 内执行：置满 source-completion-attempts（=6，永久跳过欠账 tail），清除 update 围栏标记
import subprocess
import sys
from pathlib import Path

PYROOT = Path("/home/sunzhihua/.hermes-web-ui/desktop-runtime/hermes/0.22.5/linux-x64/python")
VENV_PY = PYROOT / "venv" / "bin" / "python"

code = r'''
import sys
from pathlib import Path
sys.path.insert(0, "/home/sunzhihua/.hermes-web-ui/desktop-runtime/hermes/0.22.5/linux-x64/python")
from pm.environments import install_state_dir
d = install_state_dir(Path("/home/sunzhihua/.hermes-web-ui/desktop-runtime/hermes/0.22.5/linux-x64/python"))
print("state_dir:", d)
attempts = d / "source-completion-attempts"
attempts.write_text("6", encoding="utf-8")
print("attempts ->", attempts.read_text())
pending = d / "source-completion-pending"
if pending.exists():
    pending.unlink()
    print("pending marker removed")
else:
    print("no pending marker at", pending)
'''
r = subprocess.run([str(VENV_PY), "-c", code], capture_output=True, text=True)
print(r.stdout)
print(r.stderr[-500:] if r.returncode else "")
