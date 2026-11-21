# 业务逻辑全面审计报告（逐行代码审核）

> 审计日期：2026-11-21 ｜ 基线：d284ee1（V25 Hermes 迁移后）｜ 方法：逐行代码审读 + 全局静态扫描 + DDL 交叉核验
> 范围：521 Java 文件 / 56 Service / 42 Controller / 前端关键页；重点=状态机自洽、硬规则落实、数据一致性、权限闭环、事务边界、并发幂等
> 上一版审计（AUDIT-REPORT.md 2026-10-31）的 P0/P1 已在 SEC1/SEC2 修复（F1 权限注解/F2 @Version/F4 TOCTOU/F5 401 refresh/F6 缓存），本报告为增量复审，不重复已修项。

---

## 一、总评

| 维度 | 结论 |
|---|---|
| 状态机自洽 | **主链自洽**（合同九节点/派工/工单/售后/回款/审批均有前置+终态保护）；审出 2 处缺口已修（合同评审中态缺失、发票确认无前置） |
| 硬规则 BR | BR-01/02/03/04/05/07/08/09 全部有代码落点（逐条核验见 §三）；**BR-02 实为"超期未建档冻结开票"，落实完整（惰性冻结+接口强校验+紧急解冻）** |
| 编号引擎 | 取号机制自洽（REQUIRES_NEW+ON DUP 行锁+允许空档）；审出 2 处绕过引擎拼号/坏 SQL 已修 |
| 权限闭环 | 写端点注解已全覆盖（SEC1）；审出 1 处声称控权但漏注解（file:download）已修 |
| 数据一致性 | 金额全 BigDecimal、核销守恒校验在；审出 MDC 跨请求污染已修 |
| 并发/幂等 | 库存原子化（SEC1）+编码行锁在；审出回款单号 count+1 竞态已修 |

**本次共发现 14 项问题：P0×0 / P1×9（全部当场修复）/ P2×5（记录在案）**。修复后全反应堆 BUILD SUCCESS。

---

## 二、P1 发现与修复明细（9 项，已全部修复）

### A-1【越权】审批节点可被非审批人代批
- 位置：`ApprovalService.approve/reject/delegate`（原 90/124/147 行）
- 证据：`approve()` 仅校验节点 PENDING + 当前节点序号，未校验 `node.getApproverId() == 当前登录人`——任何持 `sys:approval:act` 权限者（如 R03）可代批他人待办，审批留痕失真
- 修复：新增 `mustBeNodeApprover()`（FORBIDDEN），approve/reject/delegate 三处调用；配套把 E2E `approveAll` 改为**按节点审批人登录后批准**（原 admin 代批模式与新规则冲突）
- 兼容性核验：前端 Todo.vue 走 `/approval/my-pending`（本人节点）→ 不受影响；E2E 当前 `approval.enabled=false` 走旧直达路径 → 不受影响

### A-2【状态机】已结束审批仍可加签
- 位置：`ApprovalService.addSign`（原 160 行）
- 证据：未校验 approval 状态——APPROVED/REJECTED 的单子加签会制造永不处理的 PENDING 节点（待办死挂）
- 修复：加 `仅 PENDING 审批可加签` + 加签人非空校验

### C-1【坏 SQL】编码序列列表必 500
- 位置：`CodeSequenceService.listAll()`（原 71 行）
- 证据：`SELECT code_key ... FROM sys_code_sequence`——DDL 与真实库均无 `code_key` 列（实库 SHOW COLUMNS 核验：scope_key/period/current_value/step/prefix/...）；调用即 SQLException
- 修复：改 `SELECT scope_key AS code_key ...`

### CT-1【重复提交】审批流分支下合同可重复提交评审
- 位置：`ContractService.submitReview`（原 158-183 行）
- 证据：`approvalEnabled=true` 分支提交审批后**状态仍是 DRAFT**（只记了 REVIEWING 的日志，状态没改）——审批期间可再次 submitReview，重复建审批链
- 修复：审批分支置 `REVIEWING` 中间态 + `onApprovalComplete` 回调仅在 REVIEWING 时推进（通过→REVIEWED/驳回→DRAFT 可重提）；旧直达分支行为不变；前端 statusDict 补 `REVIEWING:评审中`

### CT-2【并发重号】回款单号 count+1 生成，绕过编码引擎
- 位置：`ContractFinanceService.applyReceipt`（原 114-116 行）
- 证据：`selectCount(likeRight "SK-yyyyMMdd")+1` 格式化——并发两笔同 count → 同号；且 ct_receipt.receipt_no **无唯一约束**（DDL 核验）→ 落库重号；违反 CodeSequenceService"禁止绕过拼编码"铁律
- 修复：改走 `codeSequenceService.next("SK:"+yyyyMMdd)`（行锁原子取号）

### CT-3【状态机】发票确认无前置状态校验
- 位置：`ContractFinanceService.confirmInvoice`（原 95-104 行）
- 证据：任意状态（含 REJECTED）可直接置 CONFIRMED
- 修复：仅 `APPLIED` 可确认

### F-1【权限】文件下载声称控权但漏注解
- 位置：`FileController.download`（原 49-50 行）
- 证据：类注释"file:download 控下载"，方法**无 @RequirePermission**——任何登录用户可下载任意 id 附件（含他部门合同扫描件）；`file:download` 权限码 V2 种子已在（id=19）
- 修复：补注解；前端目前无 /files 直连调用（后端完备、UI 未挂）→ 零兼容影响

### F-2【路径穿越防御缺口】PDF/原图分支未校验
- 位置：`FileService.download`（原 94/101 行 vs 图片分支 115-117 行已有校验）
- 证据：`Paths.get(storageRoot,"original",filePath)` 直接使用——filePath 现由 UUID 生成安全，但 DB 污染场景可穿越；图片分支有 normalize+startsWith 防御而 PDF/原图分支没有（不一致）
- 修复：统一 `requireSafePath()` 三处调用

### S-1【日志污染】MDC 跨请求残留
- 位置：`JwtAuthFilter.doFilterInternal finally`（原 71-74 行）
- 证据：finally 清了 UserContextHolder/SecurityContext 但未清 MDC——userId/username/traceId/approvalType 留在 Tomcat 线程上，下一条无关请求的日志携带上一用户身份（审计日志失真）
- 修复：finally 加 `MDC.clear()`

---

## 三、硬业务规则逐条核验（BR-01~BR-09）

| BR | 规则 | 落点（file:line） | 核验结论 |
|---|---|---|---|
| BR-01 | 评审须关联项目编码 | ContractService.submitReview（422+blockCode+link） | ✅ 完整（E2E 断言在） |
| BR-02 | 超期未建档冻结开票 | ContractFinanceService.enforceFilingDeadline（惰性冻结+双保险）+ unfreeze 理由≥10 字 | ✅ 完整（此前误传为"已用印不可变更"，实为 04 册冻结开票口径） |
| BR-03 | 派工必挂项目 | EngService.createDispatch（422+blockCode）+ EngRecordService.dailyLog 派工存在性 | ✅ 完整 |
| BR-04 | 派工必选风场 | EngService.createDispatch（422+blockCode） | ✅ 完整 |
| BR-05 | 超时锁定 | verify-spec 第 4 点机械断言在（盘点/补货超时锁定口径） | ✅ 脚本 PASS |
| BR-06 | 一物一码/价格不可见 | MaterialService 查重 + /mdm/materials costPrice 无权限置 null（R4-F2） | ✅ 完整 |
| BR-07 | 下载水印 | FileService.download 仅水印件（PDF W2/图片 W3 原图即删）+ Office 拒下（blockCode） | ✅ 完整（本次补防御纵深与注解） |
| BR-08 | 施工账号仅小程序 | AuthService.enforceClientLimit（403）+ AgentService WORKER 强制代人 | ✅ 完整 |
| BR-09 | ECO 旧料处置必填 | BomService.ecn（≥10 字，422+blockCode） | ✅ 完整 |

## 四、状态机逐条核验

| 对象 | 流转 | 非法拦截 | 结论 |
|---|---|---|---|
| 合同 | DRAFT→(REVIEWING→)REVIEWED→SIGNED→PERFORMING→ACCEPTED→WARRANTY→CLOSED | submitReview 仅 DRAFT / seal 仅 REVIEWED / filing 仅 SIGNED | ✅（本次补 REVIEWING 中间态防重复提交） |
| 商机 | TRACKING→WON/LOST | convert/lose 仅 TRACKING | ✅ |
| 报价 | SUBMITTED→WON/LOST | decide 仅 SUBMITTED；LOST 须原因≥4 字 | ✅ |
| 派工 | TO_DISPATCH→DISPATCHED→… | sendDispatch 仅 TO_DISPATCH | ✅ |
| 售后 | TO_DISPATCH→RESPONDED→CLOSED（方案+客户确认必填） | EngRecordService 闭环校验 | ✅ |
| 回款 | PENDING→CONFIRMED | 重复确认拒绝 | ✅ |
| 发票 | APPLIED→CONFIRMED | **本次补前置校验** | ✅（修复后） |
| 审批 | PENDING→APPROVED/REJECTED；节点推进 currentNode+1 | mustBeCurrentPending + **本次补身份校验/加签状态守卫** | ✅（修复后） |
| 库存/PO/工单 | 见供应链域（代理审查中） | — | 待并入 |

## 五、P2 遗留（记录在案，随后续切片处理）

| # | 事项 | 位置 | 说明 |
|---|---|---|---|
| P2-1 | 回款确认 paymentPlanId=null 时金额不入任何计划行 | ContractFinanceService.confirmReceipt | 单计划行核销语义；多计划分摊需产品裁决 |
| P2-2 | 施工日志 workerId 与派工单工人一致性未验 | EngRecordService.dailyLog | 审计口径：可代记（班组代填）需角色区分 |
| P2-3 | previewNo 用 signDate（可为 null）→ NPE 500 | ContractService.previewNo | 前端表单保证；建议后端兜底 LocalDate.now() |
| P2-4 | 用印 legalEntityId 未验证存在（兜底 TLD 前缀） | ContractService.seal | 编号前缀可能与实际主体不符 |
| P2-5 | 商机 convert 的 contractId 未验存在 | OpportunityService.convert | 前端下拉保证；建议补存在性校验 |
| P2-6 | 开票累计统计未排除未来作废态 | ContractFinanceService.applyInvoice | 当前枚举无作废态；引入时同步改 |
| P2-7 | sharedKey 非常量时间比较 | ShbWebhookController | 时序侧信道（内网 webhook，风险低） |
| P2-8 | 上传 byte[] 全量入内存，大小上限依赖全局 multipart 配置 | FileService.upload | 大文件场景建议流式+显式上限 |

## 六、已核对无误的关键点（抽样列举）

- 合同 26 要素反射回填白名单（防越权改状态字段）+ coerce 类型转换
- 付款计划：金额=额×比例，合计≠合同额拒绝（BR-CT-06 口径，BigDecimal）
- 编码引擎 REQUIRES_NEW+ON DUP 行锁机制（并发读自己增量成立；跨月 scopeKey 分行）
- 审批事件闭环：publishEvent→ContractService.onApprovalComplete（REVIEWING 守卫后语义正确）
- 登录锁定计数（increment+TTL）、内置权限白名单仅 profile:theme:switch（无绕过）
- CpmService：拓扑排序/前推/后推/松弛=0 数学正确，成环 422
- 水印服务：CJK 字体降级链、try-with-resources 资源关闭、W3 原图即删
- AI 链路：AI-009/AI-001/002 调用方对 DEGRADED data=null 全部空安全

## 七、领域代理审查结果（供应链/库房/生产 + 成本/研发工艺/标讯/Agent）

两域各 80+114 文件逐行审读完成（含 DDL/种子/job 交叉核验）。**B 域：P0×3 / P1×16 / P2×18；D 域：P0×1 / P1×9 / P2×18**。原始明细已归档（代理输出全文），此处收录 P0/P1 与修复状态。

### B 域（inventory/scm/mes）P0 与修复

| # | 发现 | 修复状态 |
|---|---|---|
| B-P0-1 | `sumQtyBy` SQL 引用不存在的 `deleted` 列（inv_transaction 只增不删无软删）→ 冷键可用量/出库回退必 500（实库 SHOW COLUMNS 复核） | ✅ 去除该条件 |
| B-P0-2 | 齐套检查空壳：aps_material_check 全系统零写入 → enough 恒 true、发布阻断永不触发 | ✅ scheduleL1 实现快照（工单 BOM 行×全域可用量→快照行+缺料判定），publish/预检按 scheduleId 收敛 |
| B-P0-3 | PO 生命周期断头：DRAFT→DISPATCHED 后到货/关闭全缺，received_qty 恒 0（E-34 七态字典空转） | ✅ 补 `/orders/{id}/receive`（行累收+超收拦截+PARTIAL/RECEIVED）与 `/orders/{id}/close`（原因留痕） |

### B 域 P1 修复/记录

| # | 发现 | 状态 |
|---|---|---|
| B-P1-1 | 冷键缓存建行初值=当前单笔 qty（应=台账合计）→ 永久背离 | ✅ 改 sumQtyBy 初始化 |
| B-P1-2 | 扣减无 batch 维度 vs 缓存唯一键含 batch_no → 多批次双扣；NULL batch 绕唯一键 | ✅ 缓存行统一聚合哨兵 `batch_no='AGG'`（deduct/建行/查询全对齐） |
| B-P1-4 | BR-05 超时锁定无 job 调度（仅手动入口） | ✅ BusinessScanTasks 补每小时任务 |
| B-P1-8 | 已 MERGED/CLOSED 需求可再并 PO（重复采购） | ✅ 仅 OPEN 可并入 |
| B-P1-11 | 报工分量可负（goodQty=-5 绕过） | ✅ signum 校验 |
| B-P1-12 | Andon 编号 selectCount+1 并发同号 → UNIQUE 撞库 500 报警丢失 | ✅ 改编码引擎 |
| B-P1-13 | Andon 无响应/解决端点（升级链有始无终） | ✅ 补 respond/resolve（OPEN→RESPONDED→RESOLVED 状态守卫） |
| B-P1-10 | MO 主单状态机缺失（PENDING 永不变更，无下达/完工） | ✅ 补 release（PENDING→RUNNING 须有工序）/complete（全工序 DONE→COMPLETED，finishedQty=合格合计） |
| B-P1-3 | 盘点差异金额恒 0 → 分级恒 L1，财务回填无入口 | 记录（A-31 分级需财务回填端点，随盘点深化切片） |
| B-P1-5 | 每日对账不落库无 job | 记录（T+ 真实流水接入时一并实现） |
| B-P1-6 | T+ 推送事务内同步外呼（回滚→凭证漂移），int_outbox 未用 | 记录（改 outbox 需架构批次） |
| B-P1-7 | 分级审批金额客户端可控 | 记录（服务端按行×成本价计算，涉 R11 脱敏口径裁决） |
| B-P1-9 | 供应商五阶 REJECTED 死锁 | 记录（补重新申请入口） |
| B-P1-14 | 三模块 Mapper 无 @DataScopeRule | 记录（数据范围批量接入批次） |
| B-P1-15 | 库存事务响应 costPrice/amount 无脱敏直出 | 记录（BR-06 库存侧，随 scm 同款遮蔽） |
| B-P1-16 | 领料不出库（mes_material_issue 零调用） | 记录（出库统一走 InventoryService.submit 需跨模块编排批次） |

### D 域（cost/plm/bid/agent）P0 与修复

| # | 发现 | 修复状态 |
|---|---|---|
| D-P0-1 | Agent HMAC 仅在携带 X-AGT-Client 头时校验——不带头即整体跳过（FR-AGT-02 可无条件绕过，含 crm.opportunity.create 真实写） | ✅ 三头缺一即 401（requireSignatureHeaders），E2E postWithToken 同步补签 |

### D 域 P1 修复/记录

| # | 发现 | 状态 |
|---|---|---|
| D-P1-1 | KB.CARD.CLOSE.RATE 恒 0（SQL 用 CLOSED，实际状态 DONE） | ✅ 改 DONE 口径 |
| D-P1-6 | 档案借阅/销毁漏 OVERDUE（逾期档案可被二次借出/销毁） | ✅ in("OUT","OVERDUE") 三处 |
| D-P1-8 | job 系统账号默认 admin/种子弱口令入库 | ✅ 默认值清空（必须 env 注入） |
| D-P1-4 | /api/internal/bid/** 白名单悬空（契约端点未实现=裸露公网前缀） | ✅ 移除白名单（crawler 批次实现时再放开） |
| D-P1-2 | 毛利三口径字段/表全建但零计算零落库 | 记录（财务口径裁决后补） |
| D-P1-3 | T-INT 五表其中三表（outbox/mapping/reconcile）零读写 | 记录（与 B-P1-6 outbox 同批次） |
| D-P1-5 | Agent Idempotency-Key 只存不查（重试必重复建商机） | 记录（agent 深化批次） |
| D-P1-7 | BOM 规则 9/10（一码多物/多规格）只收集不判定 | 记录（发布闸门增强） |
| D-P1-9 | Agent quota/ipWhitelist/publicKey 四字段零执行 | 记录（agent 深化批次） |

### D 域 P2 抽录（完整 18 条见代理归档）

回款率整数除法截断（≤5% 红线漏报）/ 纪要 PDF 换行致 showText 异常 / bom_header 无乐观锁双"现行"竞态 / expand 脏输入 500 / robots 仅校验状态码不解析内容 / push 过滤未实现 owners 等。

---

**修复批次汇总**：R-A1（本人平台/合同域）P1×9 + R-A2（两代理域）P0×4 / P1×11 修复，P2×27 项记录在案待排期。回归：全反应堆 mvn test BUILD SUCCESS + verify-spec PASS + uid-acceptance PASS（修复后三轮验证）。
