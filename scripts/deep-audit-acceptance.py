#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""deep-audit-acceptance.py — SEC-R25 深度整改防回潮门禁（机器可证）。

对 SPRINT-R25 的每项整改落为静态断言：任何一条被回潮即 FAIL(exit 1)。
与 uid-acceptance.py 同口径（PASS/FAIL 行输出），供 CI/验收双脚本串联。
"""
import os
import re
import sys

try:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
except Exception:
    pass

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
failures = []


def check(name, ok, detail=""):
    print(("PASS  " if ok else "FAIL  ") + name + (("  | " + detail) if detail else ""))
    if not ok:
        failures.append(name)


def read(path):
    try:
        with open(os.path.join(ROOT, path), encoding="utf-8", errors="replace") as f:
            return f.read()
    except OSError:
        return None


def walk(rel, exts):
    base = os.path.join(ROOT, rel)
    if not os.path.isdir(base):
        return []
    hits = []
    for dirpath, dirnames, filenames in os.walk(base):
        dirnames[:] = [d for d in dirnames if d not in ("target", "node_modules", "dist")]
        for fn in filenames:
            if exts and not fn.endswith(exts):
                continue
            hits.append(os.path.join(dirpath, fn))
    return hits


# D1 mapper XML：项目为 MyBatis-Plus wrapper 路线，mapper XML 结构性不存在（无 ${} 注入面）
xmls = [p for p in walk(".", ".xml") if "mapper" in os.path.basename(p).lower()]
check("D1 mapper XML 文件数=0（无 ${} 注入面）", len(xmls) == 0, "found=%d" % len(xmls))

# D2 MyBatis 注解 SQL：防注解 SQL 回潮（含 ${} 动态拼接的高危载体）
java_paths = []
for rel in ("projlife-modules", "projlife-common", "projlife-security",
            "projlife-ai-gateway", "projlife-file-service", "projlife-job", "projlife-api"):
    java_paths.extend(walk(rel, ".java"))
ann_total = 0
ann_risky = []
for p in java_paths:
    src = open(p, encoding="utf-8", errors="replace").read()
    if not re.search(r"@(Select|Update|Insert|Delete)\s*\(", src):
        continue
    ann_total += 1
    # 剔除 @Value("${...}") Spring 占位符后仍含 ${ 即视为拼接风险
    # （门禁首跑纠偏：InvStockCacheMapper 的 #{} 原子条件 UPDATE 是 SEC1 的正确设计，允许）
    cleaned = re.sub(r'@Value\("[^"]*"\)', "", src)
    if "${" in cleaned:
        ann_risky.append(os.path.relpath(p, ROOT))
check("D2 注解 SQL ${} 拼接数=0（注解 SQL 共 %d 文件，全部 #{} 参数化）" % ann_total,
      len(ann_risky) == 0, "risky=%s" % ann_risky)

# D3 前端 v-html：XSS 注入面防回潮
vh = 0
for p in walk("projlife-web/src", (".vue", ".js")):
    if "v-html" in open(p, encoding="utf-8", errors="replace").read():
        vh += 1
check("D3 前端 v-html 使用文件数=0", vh == 0, "found=%d" % vh)

# D4 V34 财务/幂等唯一约束齐备
v34 = read("db/migration/V34__finance_idempotency_uk.sql") or ""
need = ["uniq_receipt_no", "uniq_invoice_no", "uniq_change_no", "uniq_outbox_idem", "uniq_count_line"]
check("D4 V34 五处唯一约束齐备", all(k in v34 for k in need),
      "missing=%s" % [k for k in need if k not in v34])

# D5 财务 CAS 守卫 + 行锁（资金竞态防回潮）
cfs = read("projlife-modules/module-contract/src/main/java/com/projlife/contract/service/ContractFinanceService.java") or ""
cas = ('ne(CtReceipt::getStatus, "CONFIRMED")' in cfs
       and 'ne(CtInvoice::getStatus, "CONFIRMED")' in cfs
       and "FOR UPDATE" in cfs)
check("D5 confirmReceipt/confirmInvoice CAS + applyInvoice FOR UPDATE 在位", cas)

# D6 审批状态机装箱比较防回潮（RC_REF_COMPARISON）
aps = read("projlife-modules/module-org/src/main/java/com/projlife/org/service/ApprovalService.java") or ""
check("D6 审批节点比较已 Objects.equals",
      "Objects.equals(approval.getCurrentNode(), node.getNodeSeq())" in aps)

# D7 traceId 入站净化防回潮（CWE-113 响应头拆分）
t = read("projlife-common/src/main/java/com/projlife/common/web/TraceIdFilter.java") or ""
check("D7 TraceIdFilter sanitize 净化在位", "private static String sanitize(" in t)

# D8 售后宝节流：锁内预约时间槽 + 锁外休眠（SWL_SLEEP_WITH_LOCK_HELD 防回潮）
s = read("projlife-modules/module-integration/src/main/java/com/projlife/integration/shb/ShbClient.java") or ""
check("D8 ShbClient 节流时间槽锁外休眠", "slot = Math.max(lastReadAt + READ_INTERVAL_MS, now)" in s)

# D9 看板灯色死变量 redRatio 防回潮（文档与行为一致性）
k = read("projlife-modules/module-cost/src/main/java/com/projlife/cost/service/KbMetricService.java") or ""
check("D9 KbMetricService redRatio 死变量已移除", "redRatio" not in k)

# D10 前端 vite 版本钉（esbuild 漏洞链修复防回潮）
pkg = read("projlife-web/package.json") or ""
check("D10 vite=5.4.21（esbuild 修复链）", '"vite": "5.4.21"' in pkg)

# D11 S32 财务并发回归测试在位（并发正确性的机器证明载体）
t32 = read("projlife-api/src/test/java/com/projlife/api/S32FinanceConcurrencyTest.java") or ""
check("D11 S32 财务并发回归在位",
      "concurrentConfirmCreditsOnce" in t32 and "concurrentApplyInvoiceNeverExceeds" in t32)

print()
if failures:
    print("deep-audit 门禁: FAIL（%d 项未过）：%s" % (len(failures), "、".join(failures)))
    sys.exit(1)
print("deep-audit 门禁: PASS（11/11）")
