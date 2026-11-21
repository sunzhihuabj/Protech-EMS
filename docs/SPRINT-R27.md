# SPRINT-R27 · 深度整改三期（SEC-R27：查后插族收敛 + 跨表守卫原子化 + 行锁串行化）

> 日期：2026-11-21 ｜ 前置：R26（SEC-R26 B 类状态机 CAS 化约 75 处 + C 类长事务重构）
> 方法：四问框架延续——R26 跳过清单的"查后插-需唯一键策略"逐处落地；每处先核实 DB 唯一键存在性与存量重复，**键不存在处拒绝造键（V35 取消，零加键）**，改用行锁串行化或记录化跳过。

---

## 一、insert-first / catch-DuplicateKey 收敛（配既有唯一键）

| 病灶 | 唯一键 | 改造 |
|---|---|---|
| BidService.ingest 层2 raw 落库（:174） | bid_raw.uniq_bid_raw_hash | catch → 回查公告幂等短路 HASH_DUPLICATE（层 2 语义等价） |
| BidService.ingest 公告落库（:224） | bid_notice.uniq_bid_notice_hash | catch → 幂等短路；**URL 去重不加键**——url varchar(1000) 超唯一键 3072 字节上限，前缀键语义失真，层 1 应用层预检承担（实证存量 no-dup） |
| UserService.create（:100） | sys_user.uniq_user_name / uniq_user_code | catch → 按实际冲突列回原文案（"登录名已存在"/"工号已存在"，查重预检的 DB 兜底） |
| ScmService.register（:104） | scm_supplier_onboarding.uniq_onboarding_supplier | catch → 回原文案"该供应商已有准入档案" |
| BidService.saveSubscribe（:394） | bid_subscribe.uniq_bid_sub_user | catch → 回查改更新（每用户一条语义不变） |

## 二、upsert 收敛（update-first + 冲突回查）

- **BidService.scoreWithActiveRule**：selectOne→insert/update 三段式 → 条件更新（uniq_bid_match notice_id+rule_version）→ rows=0 再插入 → 撞键回查更新（并发双打分不再 500/丢分）

## 三、行锁串行化（无键可造处的正确解）

- **SlowMovingService.autoScanFromBatches**：候选批次 `selectList(...).last("FOR UPDATE")`——并发双跑在后跑者获锁后才建立快照读，能看到先跑者已提交的未闭环台账，"同物料重复登记"消除（inv_slow_moving 无"仅一条生效"可表达键，历史 DISPOSED 行合法共存）
- **ArchiveService.borrow**：档案行 FOR UPDATE——同档案并发借出串行化，第二个事务获锁后看到先借者的 OUT 记录（arc_borrow 借阅历史合法多行，无法加键）
- **DeptService.delete**：**JOIN-UPDATE 原子守卫删除**——`SysDepartmentMapper.deleteIfVacant`（LEFT JOIN 子部门/在职用户 + WHERE c.id IS NULL AND u.id IS NULL）一条 UPDATE 完成"双守卫+逻辑删"，绕 MySQL 1093 自表子查询限制；rows=0 回查区分"已删幂等/下级部门/在职用户"三态，文案原样保留（**H2 MODE=MySQL 直接兼容，预案未启用**）

## 四、定级跳过（证据齐备、如实入档）

- **MdProjectService.create 三重查重**：`nameRuleService.tripleCheck` 命中需人工填 ≥10 字新建理由——**刻意的人工在环语义，非竞态病害**；projectCode 走编码引擎天然唯一；farm+phase+产品线集合逻辑无法表达为键。跳过
- **ThdPortalService.grantWorker isBlacklisted 查后插**：thd_worker_project 授权历史合法多行（GRANTED/REVOKED/FROZEN 共存），"仅一条生效"无键可表达；黑名单为低频管理操作、窗口极小——记录化跳过，根治需"生效授权部分唯一索引"schema 语义定义
- **BomService 双发布残余**：需 DB 端 (form,view,line,model)+is_current=1 部分唯一索引——延续 R26 入档

## 五、机器证明

| 门禁 | 结果 |
|---|---|
| mvn test 全反应堆 | **BUILD SUCCESS，surefire 154 tests / 0 failures / 0 errors** |
| deep-audit-acceptance.py（扩至 16 断言） | **PASS 16/16**——D16 新增：DuplicateKeyException 捕获 8 处 + FOR UPDATE 行锁 9 处（体量下限 4/4） |
| verify-spec / uid-acceptance | PASS / PASS |
| SpotBugs 4.9.6.0 复扫 | **P1 = 0**（164 findings，较 R26 净增 3 项均为新构造器/回查实体的 POJO 暴露惯例 EI_EXPOSE_REP2，P2 接受档） |

## 六、余项（后续批次）
- E 类 38 处越权面：随 projlife-dev 合并线整体带入（决策不变）
- ThdWorker/BomService 的 schema 级根治（部分唯一索引语义定义）
- PIT/JaCoCo/dependency-check/axe：仍未跑（耗时项诚实标注）
