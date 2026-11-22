# ProjLife 专家评审意见书（2026-11-22）

> 评审团：5 位独立专家（fresh-eyes 只读审计，互不知晓彼此结论，完成后交叉验证）
> 评审对象：projlife-dev-ui@51a81f9（后端 482 Java 文件/45 Controller/351 端点 + 前端 66 视图/79 组件 + MySQL 168 表 + 34 测试文件 192 用例）
> 各专家完整报告随附（原文保留），本意见书为交叉验证后的合并定级。

---

## 一、总览

| 专家 | 成熟度/健康度 | P0 | P1 | P2 | 报告 |
|---|---|---|---|---|---|
| 🏛️ 架构师 | 7/10 | 0 | 3 | 17 | §附1 |
| 🔒 应用安全 | 开发态水位（不宜对公网） | **1** | 6 | 9 | §附2 |
| 🎨 UI 画面与前端功能 | 6.5/10 | 0 | 17 | 22 | §附3 |
| 🗄️ DBA | 6.5/10 | 0 | 2 | 15 | §附4 |
| 🧪 测试质量 | 6/10 | 0 | 3 | 12 | §附5 |
| **合并（交叉验证后）** | — | **1** | **14** | **~30** | 本文档 |

**五方一致的高分项**（避免误读评审为否定）：模块化单体分层单向无环（架构 A 组交叉验证通过）、断言文化优于同规模项目（伪测试仅 2.4% vs 业界 20-40%）、DECIMAL 口径零混用（DBA B-1 全量实测）、令牌体系与对比度真算学门禁（UI/测试双方确认为"最不怕重构"的门禁）、JWT 过滤/路径穿越/SQL 参数化工程质量扎实（安全总评原话）。

---

## 二、P0（1 项——立即修）

### P0-1【安全】contract:view_price 字段级脱敏被存量端点完全绕过
- **证据**：脱敏只存在于新建的 `/summary`（ContractService.java:120-166）。存量 `GET /api/v1/contract`（列表，:57-63）与 `GET /{id}`（详情，:65-69）**直接返回 CtContract 实体全量 JSON**——amount/taxRate/paymentTerms 原样输出。种子坐实受害角色：R05 商务主管持 contract:view(46)/list(47) 而无 view_price(49)（V2__seed_base.sql:113-116），store@demo 备注"不得见价格"。
- **攻击场景**：无金额权限角色 curl 列表一次拉全公司合同金额/税率/付款条款——BR-06"服务端字段级防线"只挡住了摘要页（R30 新入口），存量主入口裸奔。
- **修复**：列表与详情统一脱敏（实体→DTO 转换层按 view_price 置 null，A-07 唯一形态；或 Jackson 序列化视图）。**注意**：有 view_price 的调用方（fin/ Administrator）不受影响；前端 Contracts.vue 列表金额列对 R05 本来就该显示 ***。
- **连带**：S33 已锚定 summary 脱敏——补列表/详情脱敏断言（R05 调列表 amount=null）。

## 三、P1（14 项，按域分组）

### 安全域（6 项）
1. **AI 写端点绕过 assertVisible（横向写越权）**：ContractAiService.analyzeRisk/extract/**confirmExtract（直接改写合同金额/名称）**/adoptRisk、ContractDispatchService.dispatch 全部 mustGet 无范围校验（ContractAiService.java:305-311；对照同文件读端点都有 assertVisible——是遗漏非口径）。修：统一 assertVisible。
2. **列表级数据范围拦截覆盖率≈0**：165 个 mapper 仅 2 个 @DataScopeRule（SysUser/CrmOpportunity）——SELF 档用户合同/工单列表看到全量（与 P0-1 叠加成规模化泄露）。
3. **AI 网关 8090 与文件服务 8091 零认证**（pom 无 security 模块）+ docker-compose 公网映射 + `/ai/v1/call` 无配额/频控（每次 spawn WSL 进程最长 180s）→ DoS + 伪造 operatorId 写审计。修：internal-key 门复用（各 ~20 行）+ compose 摘除公网映射 + 每用户配额。
4. **"动手"档门禁仅一个全局开关**：allowHands=true 期间任意登录用户可切 hands 档 → prompt injection 驱动 WSL 内 terminal/file 工具（AgentConfigController.java:39 + AiGatewayController.java:237-252）。修：hands 档按用户白名单（sys_config → 按角色/用户表）。
5. **登出/改密不撤销 refresh token**（AuthService.java:143-149 只按 jti）→ 被盗 refresh 7 天内可无限复活会话。修：按 uid 撤销时间戳（refresh iat < 撤销点即拒）。
6. **JWT/internal-key 默认值无启动期 fail-fast**（yml:53-55 + SecurityProperties.java:14 双份默认 + compose 漏配注入）+ **seed 全账号 12345678 上生产即引爆**（含 R20 全权限 Administrator，V32）。修：prod profile 启动校验器 + seed 上线前随机化流程。
7. （P1 补）**file:download 无业务对象范围校验**（FileService.download:92-96 仅按附件 id）+ files list 无权限注解（FileController.java:43-46）→ 持权者枚举下载他人合同扫描件。

### 架构域（2 项）
8. **错误码语义大面积错位**：209 处 badRequest 约 2/3 实为状态机/业务规则违规（应走 422 blocked 结构化 blockCode，现 blockCode 写在 message 文本里；409 CONFLICT 仅 5 处）——前端无法区分"改输入"与"改状态"，BR-xx 卡点协议实质未落地。
9. **分页上限死校验**：PageReq @Max(pageSize≤200) 全仓 59 处绑定无一处 @Valid + PaginationInnerInterceptor 未 setMaxLimit → pageSize=999999 全表查询。**三方共识**（架构师 B2 + 安全 C-4 + DBA C-2 独立发现——最高置信度）。修：`paginationInnerInterceptor.setMaxLimit(200L)` 一处改全站。

### UI/前端域（3 项）
10. **4 个静默断功能**：MainLayout 待办角标跳 /workbench/message 应为 /todo（:41-47）；MeetingMinutes `$window.print()` 未挂载（:12）应 window.print()；PurchaseOrder 下发按钮判 detail.status==='CREATED' 而后端是 DRAFT（:28 vs ScmService.java:380）**按钮永不出现**；10 个 PtTable 页 `:total="0"` 硬编码第 2 页起数据不可达。
11. **状态字典前后端失配**：采购域前端 PENDING/ORDERED vs 后端 OPEN/MERGED/CLOSED（语义 0 命中）；合同详情缺 REVIEWING；40+ 处枚举原文（ACTIVE/GRANTED/DOING）直接上 UI。修：按域建 src/dicts/*.js 单一来源。
12. **ID 直显当名称**：legalEntityId/counterpartyId/supplierId/ownerId 裸数字面对业务用户（ContractDetail:59-60、PurchaseOrder:8/26、Workbench:53）。

### DBA 域（2 项）
13. **每日对账 job 全表扫**：`DATE(occurred_at)=?` 破坏 SARGability（EXPLAIN 实测 type=ALL），inv_transaction 增长最快表每晚线性恶化（InventoryService.java:293-295）。修：范围条件 + (legal_entity_id, occurred_at) 复合索引。
14. **日志三表零治理**：sys_operation_log/ai_call_log 无归档策略（ai_call_log request_json+response_json 全量落库 ~16KB/行，12 个月 3-12GB）；每页先全量 COUNT 再 LIMIT 深翻。修：归档/分区评估 + keyset 分页 + target_type/created_at 索引。

### 测试域（1 项）
15. **45 个写端点零测试触达**（351 端点触达率 77.8%，写端点 POST 40+PUT 5 全裸）——含 RoleController 4/4（角色管理从未被测）、文件域 5/5、AI 全入口 15/15、webhook 接收端、ContractFinance 催收 job；另有 3 个"code=0 伪测试"（S7 状态机无回读/S8 超支红灯零验证/S6 量具锁定零场景）。

## 四、P2 精选（高价值子集，完整清单见各专家附报告）

- **软删×唯一键系统性风险**（DBA B-3）：91 个唯一键不含 deleted——用户可输入自然键（username/code/dict code）删后重建必 DuplicateKey
- **旁路进程配置缺口**（DBA E-2）：job/gateway JDBC URL 无 socketTimeout（默认无限挂起占连接）；Hikari 无生产覆盖
- **机器路径三重硬编码**（架构 D1）：WSL 个人路径+Hermes 0.22.5 三处写死；VisionEngine 兜底 http://localhost:1234 入码
- **HTTP 进事务残留**（DBA E-3）：ContractDispatchService.dispatch 循环内逐接收人钉钉/微信 HTTP 外呼（SEC-R26 同族漏网）
- **Prompt injection 注入点 5 处清单**（安全 D-3）+ AI-006 每次调用全量物料样本外送（D-4）
- **rules 机制几乎弃用**（UI B1）：110 个 el-form 仅 4 个 :rules+validate；前端校验面 < 视觉红星（Contracts 11 required 只校 4 个）
- **PtLight 死组件/PtFilterBar 仅 1 页**（UI A）——Pt 套件 11 成员平均使用率 <30%
- **裸 el-table 25 文件**无骨架屏/三型空态/等宽数字（UI A4）
- **agent→crm 搭便车传递依赖**（架构 A1）+ 7 处直连 mapper 跨模块（A4，mdm 三表被四模块直插）
- **traceId 契约断裂**（架构 B3）：异常响应引导用户找 traceId 但 body 恒 null
- **front 双命名域**（架构 E3）：views/sys 与 views/system 并存
- **V29 SET 限定列 H2 兼容**（DBA D-3）+ **sys_role_permission 无 (role_id,perm_id) 唯一键**（D-2 重放静默重复授权）
- **前端第一测**（测试 D3）：src/api/request.js vitest 30 行锁住全站最公共故障面
- **门禁脚本"字符串咒语"占 35/43**（测试 E）：防意外删除强、防刻意绕过弱——文档已如实定位，注意不要误读为安全网

## 五、交叉验证结论

1. **三方独立共识（最高置信）**：分页无上限（架构 B2/安全 C-4/DBA C-2）——同一事实三个视角各自实测发现，修复优先级置顶。
2. **同族根因**：安全 B-2/B-3（数据码缺失）与 P0-1 同根——"功能权限码体系完整，数据权限体系只有 2 个 mapper 示范"。这是设计债不是实现债，需要一次性决策（DataScopeRule 推广策略 vs 按域逐个补 guard）。
3. **评审与既有整改的衔接**：DBA E-3（dispatch 通知 HTTP in transaction）是 SEC-R26 C 类长事务的漏网（当时清了 AI/CSV/T+ 三类，通知类 HTTP 在 job 循环里不显眼）——同族排查方法论有效但清单需按"外部 IO"重扫一遍。
4. **测试体系的结构性风险**：S6/S7/S8 伪测试集中在早期压切文件；S30+ 新测试反而质量高——说明"断言文化"已建立但早期文件未回补。

## 六、整改路线建议

| 波次 | 内容 | 工作量估计 |
|---|---|---|
| **第一波（P0+半日快修）** | P0-1 列表/详情金额脱敏（DTO 层）+ S33 补断言；4 个静默断功能（半天）；分页 maxLimit 一处改； nature 类测试锚点已修 | 1-1.5 天 |
| **第二波（安全 P1）** | AI 写端点 assertVisible 统一；两旁路进程 internal-key 门 + compose 摘除公网映射 + AI 每用户配额；登出撤销 refresh；prod fail-fast 校验器；hands 按用户门禁 | 2-3 天 |
| **第三波（正确性）** | 错误码重分类（209 处 badRequest 按域批量）；状态字典单一来源 src/dicts；对账 job 索引+SARG 修复；日志归档评估落地；软删×唯一键迁移评估（V39） | 3-4 天 |
| **第四波（质量基建）** | ContractFinance/ApprovalService 进程内单测；45 零触写端点按风险补 E2E（先资金链/角色管理）；request.js vitest；Pt 组件渗透（新页准入制） | 持续 |

## 附：五份专家报告原文索引
- 附1 架构师：A 依赖方向 4 项 / B API 一致性 6 项 / C God Class 3 项 / D 配置 5 项 / E 前端架构 4 项（本文件略，完整版见评审会话存档）
- 附2 安全：A 认证会话 6 项 / B 越权 7 项 / C 注入输入 5 项 / D AI 安全 5 项 / E 敏感数据 4 项
- 附3 UI：A Pt 覆盖 8 项 / B 表单 7 项 / C 信息架构 6 项 / D 数据展示 7 项 / E 交互完整 6 项 / F 令牌纪律 5 项
- 附4 DBA：A 索引实测 8+4 项 / B 列设计 4 项 / C 增长推演 2 项 / D 迁移健康 4 项 / E 连接池 4 项
- 附5 测试质量：A 断言强度 10 项 / B 覆盖盲区（78 端点清单）/ C 数据真实性 3 项 / D 可测性 3 项 / E 门禁强度 5 项

> 注：五份报告全文已在本评审会话中产出，本意见书 §三/§四 已收录全部 P0/P1 与高价值 P2 的完整证据定位；如需任一专家报告的完整 P2 清单可随时调取。
