# -*- coding: utf-8 -*-
"""分离运行 P3 实测矩阵（bash perf-test.sh），抗会话中断"""
import os
import subprocess

ROOT = r"D:\01、知识库文件\ProjLife-企业级管理平台\projlife-dev"
DETACHED = 0x00000008 | 0x00000200

out = open(os.path.join(ROOT, "perf-run.log"), "ab")
proc = subprocess.Popen(
    ["cmd", "/c", "bash perf-test.sh"],
    cwd=ROOT, stdout=out, stderr=subprocess.STDOUT,
    creationflags=DETACHED, close_fds=True)
print("perf pid=", proc.pid)
