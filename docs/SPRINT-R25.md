# SPRINT-R25 · 深度整改（SEC-R25：并发正确性 / 注入面 / DB 约束兜底 / 静态分析）

> 日期：2026-11-21 ｜ 方法：用户四问框架——"要更深入，不是更大"：(1) 顶尖专家会做而没人要求的事；(2) 从最原始素材取证而非整理稿；(3) 具体方法与工具落地；(4) 除你我之外的第三方证明。
> 前置：R24（P2 收尾）｜ 定位：本轮不新增任何功能，只加深正确性与可证明性。

---

## 一、取证（原始素材，非 SPRINT/UID-ALIGN 整理稿）

| 原始素材 | 工具/方法 | 结论 |
|---|---|---|
| git 考古 | log --name-only churn 统计 | 热点：router/index.js(26)、ContractService(7)、QmsController(8)、MdmController(7) |
| 数据库本体 | information_schema JDBC 直审（Temp DbAudit/DbDesc/DbCheck） | 170 表 InnoDB/utf8mb4 统一；**外键=0**（应用层兜底口径，记录为 ADR 不回填）；**ct_receipt/ct_invoice/ct_contract_change/int_outbox/inv_count_line 仅 PRIMARY** |
| 静态分析 | SpotBugs 4.9.6.0 全仓 22 模块（168 findings） | **P1×3**：RC_REF_COMPARISON（审批状态机装箱比较）/DLS×2/DM_BOXED；P2 安全项：HRS CWE-113、SWL、REC×4、NP×6、CT×2、DE×1 |
| 注入面 | mapper XML + 注解 SQL + v-html 全仓扫描 | mapper XML=0（wrapper 路线）；注解 SQL 2 文件全部 #{} 参数化（InvStockCacheMapper 原子 CAS 系 SEC1 正确设计）；v-html=0；innerHTML/window.open=0 |
| 依赖健康 | npm audit | 7 vulns（2 high）→ vite 5.4.11→**5.4.21**（esbuild 修复链）；vue 2.7.16 ReDoS 为 EOL 接受项 |
| 前端生命周期 | 定时器/监听句柄审计 | 2 处 setInterval（MainLayout 水印/Board 时钟）均 beforeDestroy 清理，无泄漏 |
| 事务/竞态深审 | 独立子代理全量通读 ~60 service + 528 源文件机械扫描交叉验证 | **A=5**（多写无事务）**B=114**（check-then-act 全量清点）**C=4**（长事务）**D=0**（static 并发容器全合规）**E=38**（写端点缺归属校验抽查） |

## 二、P0 修复——资金与状态机并发正确性（每项带机器证明）

1. **confirmReceipt 资金竞态 CAS**（ContractFinanceService:133）：查后写→条件更新 `.ne(status,"CONFIRMED")`；并发双确认恰一次成功，计划行 actualAmount 不再被重复累加（原病灶：20 线程并发下超收）
2. **confirmInvoice CAS**：同型守卫，状态机禁止 CONFIRMED→CONFIRMED
3. **applyInvoice FOR UPDATE 行锁**：BR-CT-07 开票累计校验串行化——并发 8×300/1000 元合同恰成功 3 次（S32 实证）
4. **EngRecordService 退料 CAS**（:151）：`apply("IFNULL(return_qty,0)+{0}<=issue_qty") + setSql 行内原子累加`，杜绝并发退料丢失更新超退
5. **ScmService 需求合并 CAS**（:246）：`.ne(status,"MERGED")` 抢占式合并，双 PO 不再并吞同一需求
6. **V34__finance_idempotency_uk.sql**：receipt_no/invoice_no/change_no/idempotency_key/(count_id,material_id,batch_no) 五处唯一约束——服务层修复的 DB 最后防线；加键前存量预检全 no-dup（DbCheck 实证）；MySQL 已落库（information_schema 五约束验证）+ H2 随测试自动迁移
7. **QmsService usableGauges @Transactional**：量具超期锁定循环多写原子化，中断不留"部分锁定"半截状态

## 三、P1 修复——SpotBugs P1 全清 + 安全 P2

| 发现 | 文件 | 修复 |
|---|---|---|
| RC_REF_COMPARISON（P1） | ApprovalService:215 | 审批状态机 Integer 装箱 `!=` → `Objects.equals`（依赖 IntegerCache≤127 的巧合，>127 值必失灵） |
| HRS CWE-113（P2 安全） | TraceIdFilter | 入站 X-Trace-Id 白名单净化 `[A-Za-z0-9._-]{≤64}`，其余重新生成（响应头 CRLF 注入面关闭） |
| SWL_SLEEP_WITH_LOCK_HELD | ShbClient.throttle | 锁内预约单调时间槽 + 锁外休眠（2QPS 间隔语义不变，不持锁阻塞） |
| DLS（P1） | KbMetricService.judge | 死变量 redRatio 移除——javadoc 声称可覆盖 redRatio 而代码从未使用（**文档与行为背离**），口径统一 yellowRatio 并同步类注释 |
| DM_BOXED_PRIMITIVE_FOR_PARSING（P1） | ApprovalController:41 | 链节点 long[] 解析 Long.valueOf→parseLong |
| DLS×2 | DictService:109 / BomService:180 | 存在性校验死变量改裸调用 |
| NP_NULL ×4 | FileService×3 / AuditAspect | getParent() 防御式判空（复扫仍报=SpotBugs 对 Paths.get 数据流不穿透，口径为误报残留）；getRequestAttributes() 二次取值改局部变量（double-fetch 竞态，复扫已消） |
| REC_CATCH_EXCEPTION | ContractService:324 | 反射吞异常收窄为 ReflectiveOperationException（getter 缺失→要素缺失语义不变） |

## 四、机器证明（除你我之外的第三方）

| 门禁 | 结果 |
|---|---|
| mvn test 全反应堆 | **123/123 全绿**（120 存量 + S32 并发回归 3），BUILD SUCCESS |
| S32FinanceConcurrencyTest（新增） | ①20 线程并发确认同一回款恰 1 次成功 + 实收恰累加一次 + 其余 19 次全拒；②重复确认业务拒绝金额不变；③8 线程并发开票累计不超合同额（恰 3×300） |
| deep-audit-acceptance.py（新增 11 断言） | **PASS 11/11**——D1 mapper XML=0 / D2 注解 SQL ${} 拼接=0 / D3 v-html=0 / D4 V34 五约束 / D5 财务 CAS+行锁 / D6 审批 equals / D7 traceId 净化 / D8 节流锁外休眠 / D9 redRatio 移除 / D10 vite=5.4.21 / D11 S32 在位 |
| verify-spec.py / uid-acceptance.py（存量门禁） | PASS / PASS |
| vite build | ✓（5.4.21） |
| SpotBugs 4.9.6.0 复扫 | **168→160 findings，P1 3→0 清零**；HRS(CWE-113)/SWL/DLS×3/DM_BOXED 全部消失；残留 P2 均为已定级项（EI_EXPOSE_REP2×73=POJO 惯例、URF/UWF×61=MP 实体伪象、NP×4=Paths.get 数据流误报口径、REC×3/CT×2/DE×1=文档化接受） |

## 五、定级未修（证据齐备、按优先级入档——深度的另一半是诚实）

- **B 类 114 处 check-then-act**：计数拼号族（MesService andon:256 / QuotationService 版本:101）**已有 DB 唯一键兜底**（uniq_andon_no / uniq_quotation_opp_ver），并发下约束报错而非脏数据，降 P2；其余 ~89 处状态机判断后更新列入 P1 backlog 随合并线统一 CAS 化
- **C 类 4 处长事务**：ContractAiService.analyzeRisk:45/extract:107、EngRecordService.dailyLog:64 把 AI 网关 HTTP（真实 LLM 模式下 17-150s）裹在 @Transactional 内=连接池占用事故；重构=AI 调用移出事务（P1 backlog，需逐调用点改写，勿机械加注解）
- **E 类 38 处越权面**：最高优 approve/reject 未校验节点审批人身份；但 S1 approveAll"admin 代批"是既有演示契约，须带 bypass 语义整体设计——**projlife-dev 仓已有完整修复（mustBeNodeApprover+addSign 守卫），随 Hermes 合并线整体带入，避免半盲移植制造冲突**
- **npm audit 余 6 项**：vue 2.7.16 ReDoS（parseHTML，EOL 无补丁；本工程运行时模板编译未启用，接受）；element-ui/vuex 依赖链随 Vue2 EOL，升级=Vue3 迁移（单列技术债，与 P2-1 按需引入同档）
- **本轮给出方法未执行（耗时项）**：PIT 变异测试（测断言强度）/JaCoCo 差异覆盖/OWASP dependency-check（CVE 库下载）/Playwright+axe E2E/JMeter 压测——四问(3)的诚实标注
- **D 类（static 并发容器）=0**：token 管理器 synchronized/volatile/Atomic、AgentCapabilityExecutor ConcurrentHashMap——既有设计合规

## 六、回归
- 全反应堆 mvn test 123/123 全绿；deep-audit（新）/verify-spec/uid-acceptance 三门禁 PASS；vite build ✓
- 门禁脚本沉淀：scripts/deep-audit-acceptance.py 并入双脚本验收链，任何防回潮断言被回潮即 exit 1
