# SPRINT-R33 · 按专家评审意见书全面整改（R32 评审 → R33 实施；两波全部落地，reactor 185/0/0）

> 日期：2026-11-22 ｜ 输入：EXPERT-REVIEW-20261122.md（5 专家 P0×1/P1×14/P2×30）
> 执行方式：本体 P0+快修（最需精确设计）+ 两路并行子代理批次（文件所有权互斥+禁构建纪律）。

---

## 第一波 + 安全波（commit 5929916，42 文件 +768/−58，reactor 174/0/0）

| 项 | 落地 |
|---|---|
| **P0-1 金额脱敏存量收口** | ContractService.page 逐行 + detail 经 `maskPriceIfNoPerm`（无 view_price/无登录态 fail-safe → amount/taxRate/paymentTerms null）；前端 maskedCols 动态 + 详情 *** + 0% 税率 falsy bug 顺修；S33 Order(4) 列表/详情断言 |
| P1 三方共识 | `PaginationInnerInterceptor.setMaxLimit(200L)` 一处改全站 |
| UI 4 静默断功能 | 待办角标 /workbench/todo；MeetingMinutes window.print()；PO 下发按钮 CREATED→DRAFT；10 页 `:total="0"` 清零（8 分页页接真 total + 2 全量数组页绑 length） |
| DBA A-1 | 对账 job DATE()→半开范围 SARG 化 + **V39 idx_txn_entity_time**（MySQL JDBC 落库实证 2 列）+ job socketTimeout=60000 |
| A1 代理（旁路进程+AI 滥用面） | ai-gateway/file-service 各复制 InternalKeyFilter（不引 security 模块，SHA-256 常量时间比较，health 豁免）；docker-compose 两端口回环绑定 + 三方密钥注入；AI 每用户日配额（200/日可配，超限 429+QUOTA_EXCEEDED 落审计）；hands 档按用户白名单（空=全拒安全默认） |
| A2 代理（会话+越权） | 登出/改密/重置密码推进**按用户撤销点**（iat≤撤销点秒级 fail-closed，rotation 不受影响）；ProdSecretGuard prod profile 启动期拒绝默认密钥；AI 写端点 assertVisible（mustGet/adoptRisk/dispatch 三处补） |
| 主应用配合件 | AiGatewayClient 发 X-Internal-Key + operatorId/operatorCode（断链接通）；面板 SPEC 补 handsOperators/dailyCallLimit；prod.yml.example 补 key 行 |

**过程坑（新增 2 条）**：①`mvn -pl projlife-api` 不带 `-am` 用 .m2 旧 jar——A2 新撤销逻辑"未生效"假象绕了一大圈诊断（探针证明 service 层正常→怀疑 HTTP 层→最终全反应堆跑出真相）；②专家写的 401 测试用 TestRestTemplate 踩坑册既有项（401+POST 流式重试 HttpRetryException）→ 改 JDK HttpClient。

## 第二波 B 批（commit 见 git log，reactor 185/0/0）

- **B1**（14 vue + 4 新字典文件，node --check 全过）：状态字典单一来源 src/dicts（26 个字典常量，值对照后端实体注释逐一核实）；14 页 ~50 处硬编码枚举清理（采购域 PENDING/ORDERED 错误字典重写 OPEN/MERGED/CLOSED、合同详情补 REVIEWING、Monitor 11 处 effect=dark 实心 tag 改 PtStatusTag）；ID→名称映射（supplierId/counterpartyId 接现成端点懒加载，legalEntityId 后端无端点降级 ID:{id}+TODO 不造假）；**顺手修 2 个死条件**（ContractDetail 解冻按钮 FROZEN→invoiceFrozen、开票确认 PENDING→APPLIED——均因枚举值不符永不命中）
- **C**（+114 断言）：伪测试修复×3（S6 量具超期锁定三重回读 +6/S7 派工五态逐态回读 +10/S8 超支三档 NO_BUDGET→GREEN→RED +14）+ **S36 资金链 E2E**（biz 申请/fin 确认双人分权贯穿、双 CAS、PARTIAL→RECEIVED 状态机、F9 全链追溯，34 断言）+ **S37 审批引擎单测**（四守卫+节点推进+越权 403，50 断言）
- 测试口径修正（业务行为全对，断言锚点三处）：S36 repeat 须重取 fin token（assertPlan 内部切 biz——**测试助手方法切登录态的副作用**）；related JdbcTemplate 别名在 H2 DATABASE_TO_LOWER 下全小写；S37 越序批文案路径是"该节点已处理"非"非当前节点"

## 明确不做（决策记录）

- **软删×唯一键迁移**（DBA B-3，91 键）：deleted 列 0/1 语义改 id 语义影响 @TableLogic 全局行为，风险大于收益——记录设计文档待专项
- **错误码全量重分类**（架构 B1，209 处）：badRequest→blocked 会联动前端 422 处理与大量测试断言，本轮只处理已结构化的 26 处 blocked（保持），全量重分类单列专项
- **日志表归档/分区**（DBA C-1）：本轮只落 keyset 前置条件（分页钳制），分区/归档需 DBA 专项评审
