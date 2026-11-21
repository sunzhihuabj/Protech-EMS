# SPRINT-R26 · 深度整改二期（SEC-R26：B 类状态机 CAS 批量化 + C 类长事务重构 + 取号收敛）

> 日期：2026-11-21 ｜ 前置：R25（SEC-R25 资金竞态 CAS ×3 + V34 唯一约束 + SpotBugs P1 清零）
> 方法：延续四问框架——R25 定级入档的未修项（A5/B114/C4）本轮全面落地；执行方式=三路并行子代理分片改造（文件级所有权互斥）+ 本体负责跨文件重构与 delicate 改动。

---

## 一、B 类状态机 CAS 化（约 75 处，覆盖 3 路子代理 + 本体）

### 本体
- EngRecordService.respond/close：TO_DISPATCH→RESPONDED、RESPONDED→CLOSED 各 CAS（售后双响应/双闭环封堵）
- MesService：startProcess TODO→DOING、finishProcess DOING→WAIT_QC/DONE（数量三件套随 CAS 落位）、qcRelease WAIT_QC→DONE/LOCKED、escalateAndons 等级 `.lt(alertLevel,target)` 条件升级（job 双跑防重）

### 子代理 1（eng/plm/project，7 文件 ~24 处）
- EngService 派工五态机（sendDispatch/startDispatch/acceptDispatch/closeDispatch/advanceUnit/advanceRectification）全 CAS，actualStart/actualEnd 等随 CAS 落位
- ThdPortalService revoke/blacklistRelease：原无守卫 → `.ne(终态)` 幂等 CAS
- BomService.release：DRAFT/REVIEW 双旧态 `.in` 抢占 + **清旧 isCurrent 改条件更新 `.eq(isCurrent,1).ne(id,self)`**——BR-PLM-01 双发布竞态的读-改-写清旧消灭；publishEcn 三分支 CAS
- PcsService publish/pause、TaskService start/finish/reviewTask/complete/markDelayed（job 双跑计数只算真落位）、ProjectService removeMember/passGate/markInProgress（mdmApi 联动随之仅触发一次）、EcoService.approve
- adjustDates/shiftDependents：无状态迁移但整行 updateById 收窄为日期字段定点更新（消除陈旧 status 回写）

### 子代理 2（inv/scm/qms/contract，9 文件 ~25 处）
- InventoryCount start/entry（**FOR UPDATE 行锁**串行化录入 vs 复核）/review/approve（approved_at IS NULL 守卫）
- SlowMoving confirm/createDisposal/approve/complete（台账 DISPOSING/DISPOSED→DISPOSED，rows=0 静默保原语义）
- Replenish approve/issue（need_backfill 条件附带）/backfill
- ScmService advanceStage 五阶推进/驳回 + supplier 置合格 + dispatch；QmsService correct/close8d/calibrate 改按列定向更新（原无守卫、覆写语义，消除整行丢失更新不新造错误分支）
- ContractChange.approve（**金额累加改 setSql 原子自增** + 合同缺失补 notFound，原为 NPE 500）；ContractDispatch.confirmRead 幂等 CAS；ContractService submitReview 双分支/seal/filing；ContractFinance.enforceFilingDeadline 惰性冻结 CAS

### 子代理 3（crm/bid/cost/org/mdm，6 文件 ~15 处）
- Opportunity convert/lose/reopen（lost_reason 显式置空——原 NOT_NULL 策略实际未清空，**意图修正**）/exitFunnel
- BidService.convert（**CAS 前置于 crmApi 调用**，杜绝并发双建商机）
- Archive giveBack/destroy/confirmTransfer；KbCard block/close/escalateRedCards（@Version 乐观锁 + 定点列更新，保 updateFill 语义）
- UserService changeStatus/resetPassword 定点 CAS；DictService.deleteType 条件删除 `.eq(isSystem,0)`（rows=0 重查区分系统内置/已删）；MdProject markMdProjectInProgress

### 跳过清单（如实入档）
- **查后插族（需唯一键策略，另行批次）**：BidService.ingest 三层去重/scoreWithActiveRule/saveSubscribe、UserService.create username/userCode 查重、MdProjectService 三重查重、ScmService.onboarding、SlowMoving.autoScan、ThdPortalService.grantWorker（isBlacklisted 检查后插）
- **跨表守卫**：DeptService.delete（子部门+在职用户，逻辑删自表子查询触发 MySQL 1093，需 mapper 自定义 SQL）；ArchiveService.borrow 与 destroy 跨表竞态窗口
- **BomService 双发布残余**：彻底根治需 DB 端部分唯一索引（超出代码批次）
- **best-effort 记录化跳过（HTTP-in-loop 加事务=制造长事务）**：DingTalkDirectorySyncService.syncAll、IntegrationOpsController.shbSyncEvents、AgentService.message（部分同步幂等可重跑）

## 二、C 类长事务重构（AI HTTP/文件 IO 移出事务，TransactionTemplate 编程式短事务）

| 文件 | 重构 |
|---|---|
| ContractAiService.analyzeRisk | AI-001 网关调用移出事务（真实 LLM 17-150s 不占 DB 连接）；风险落库收集后走 txTemplate 短事务 |
| ContractAiService.extract | 纯读+AI 调用无落库——去掉事务包裹 |
| EngRecordService.dailyLog | AI-009 移出事务；单条 insert 语句级原子 |
| ImportService.commit | 事务收窄到 handler.persist+批次留痕；**错误报告 CSV IO 与失败批次留痕移出事务——副作用修复：FAILED 批次此前随异常回滚蒸发（留痕名存实亡）** |
| InventoryService.submit/retryExceptions | 短事务①=预扣+落库+缓存联动（异常整体回滚）；T+ 推送事务外；短事务②=同步状态定向回写；retry 加 `.eq(EXCEPTION)` CAS 防并发双推。残余：事务①与推送间进程崩溃留 PENDING_SYNC 孤儿（Mock 适配器阶段可接受，入档） |

## 三、取号收敛（编码引擎统一，消灭 selectCount+1 拼号）

- MesService.raiseAndon：`AD-{yyyyMMdd}-%03d` selectCount+1 → **CodeTypes.andon(date) 编码引擎**（原拼号违反仓库"禁止绕过编码引擎"铁律）
- QuotationService.create：版本号 selectCount+1 → **uniq_quotation_opp_ver 唯一键兜底 + DuplicateKeyException 重取重试 ≤3 次**；手拼 CodeRequest 收编 CodeTypes.quotation() 工厂
- A 类余点：ContractFinanceService.remindOverduePlans 补 @Transactional（循环通知原子化）

## 四、机器证明

| 门禁 | 结果 |
|---|---|
| mvn test 全反应堆 | **BUILD SUCCESS，surefire 154 tests / 0 failures / 0 errors**（projlife-api 123 + 模块单测 31） |
| 回归修复记录 | 首轮 122/123：S12SlowDisposalTest 断言 `7500` vs `7500.0`——CAS 后返回 DB 回读实体、DECIMAL 标度致 JSON 反序列化为浮点；断言改数值比较（**去掉序列化标度假约束，非放松语义**）；门禁 D15 首跑纠偏（dailyLog 单 insert 应移除事务而非引入 TransactionTemplate，断言按实际形态定制） |
| deep-audit-acceptance.py（扩至 15 断言） | **PASS 15/15**——D12 selectCount+1 拼号清零（白名单：版本重试循环）/D13 LambdaUpdateWrapper 118 处（阈值 ≥25）/D14 SEC-R26 标记 6 文件/D15 TransactionTemplate ×3 + dailyLog 标记；汇总行改动态计数 |
| verify-spec / uid-acceptance | PASS / PASS（存量门禁零回潮） |
| SpotBugs 4.9.6.0 复扫 | **P1 = 0**（161 findings，净增 1 项为 TransactionTemplate 构造参数 POJO 暴露惯例，P2 接受档） |

## 五、余项（下一批次）
- 查后插族唯一键策略（约 10 处，配 DuplicateKeyException 捕获/重试或补唯一键迁移）
- DeptService.delete 跨表守卫（需 mapper 自定义 SQL）
- E 类 38 处越权面：仍随 projlife-dev 合并线整体带入（approve 身份校验 + S1 admin 代批契约）
- PIT/JaCoCo/dependency-check/axe：仍未跑（耗时项诚实标注）
