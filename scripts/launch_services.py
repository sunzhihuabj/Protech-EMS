# -*- coding: utf-8 -*-
"""分离启动 projlife-dev-ui 服务进程（不随当前 shell 会话退出而被杀）"""
import os
import subprocess
import sys

ROOT = r"D:\01、知识库文件\ProjLife-企业级管理平台\projlife-dev-ui"
DETACHED = 0x00000008 | 0x00000200  # DETACHED_PROCESS | CREATE_NEW_PROCESS_GROUP


def launch(name, args, log, env_extra, cwd=None):
    env = dict(os.environ)
    env.update(env_extra)
    out = open(os.path.join(ROOT, log), "ab")
    proc = subprocess.Popen(
        ["cmd", "/c"] + args,
        cwd=cwd or ROOT, env=env, stdout=out, stderr=subprocess.STDOUT,
        creationflags=DETACHED, close_fds=True)
    print(name, "pid=", proc.pid)


if __name__ == "__main__":
    which = sys.argv[1] if len(sys.argv) > 1 else "all"
    if which in ("all", "gw"):
        launch("gateway", ["mvn", "-q", "spring-boot:run", "-pl", "projlife-ai-gateway"],
               "gw-run.log", {"DB_PASSWORD": "root"})
    if which in ("all", "api"):
        launch("api", ["mvn", "spring-boot:run", "-pl", "projlife-api"],
               "api-run.log", {"SPRING_PROFILES_ACTIVE": "dev", "DB_PASSWORD": "root",
                               "SPRING_FLYWAY_ENABLED": "false"})
    if which in ("all", "web"):
        # package.json 在 projlife-web/ 子目录——cwd 必须指过去（根目录 npm run dev 会 1s 静默退出）
        launch("web", ["npm", "run", "dev"],
               "web-dev.log", {}, cwd=os.path.join(ROOT, "projlife-web"))
    if which in ("all", "job"):
        # SEC-R28：InternalJobInvoker 默认弱口令已清（审计 R-A2 ⑭）——job 进程凭据必须 env 注入
        # （V32 后种子密码口径 12345678；job-runner=E0020）；按需拉起：python scripts/launch_services.py job
        launch("job", ["mvn", "spring-boot:run", "-pl", "projlife-job"],
               "job-run.log", {"DB_PASSWORD": "root",
                               "PROJLIFE_JOB_SYSTEM_USERNAME": "job-runner",
                               "PROJLIFE_JOB_SYSTEM_PASSWORD": "12345678"})
