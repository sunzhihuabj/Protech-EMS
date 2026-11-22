# SPRINT-R28 · 双线合一（SEC-R28：projlife-dev Hermes 线并入 dev-ui UI/SEC 线）

> 日期：2026-11-21 ｜ 前置：R27（SEC-R27 查后插收敛）
> 历史定性：两仓为 **V24（c5bce44）分叉的双独立链**——dev 走 AI/Hermes 路线（V25-V28 编号已被其占用），dev-ui 走 UI+SEC 路线（自有 V25-V34）。合并=两条线的全部工作归一，**dev 侧四个迁移重编号 V35-V38**（内容不冲突、编号冲突），彻底解决 dev-ui 运行态 AI 网关为旧 mock 代码的遗留问题。

---

## 一、合并解决清单（18 冲突文件 + 4 迁移重编号）

| 冲突文件 | 解法 |
|---|---|
| InternalJobInvoker | 取 dev R-A2 ⑭：清默认弱口令，凭据必须 env 注入（运行时 `projlife.job.system-username=job-runner`/`system-password`，DB 口径 V32=12345678） |
| SecurityConfig | 取 dev R-A2 D-P1-4：移除 `/api/internal/bid/**` 悬空白名单 |
| FileController | 注释措辞取 dev |
| FileService | dev `requireSafePath` 路径穿越防御 + SEC-R25 getParent 判空 **合体**（W2/W3 两处） |
| ContractFinanceService | 块 1-3 保 notificationService（remindOverduePlans 依赖，dev 无此方法）；confirmInvoice = **dev APPLIED 前置校验 + SEC-R25 CAS 合体**（`.eq(APPLIED)` 更严）；applyReceipt 取 CodeTypes.receipt 工厂写法 |
| ContractService | submitReview = **dev REVIEWING 中间态防重复提交 + SEC-R26 CAS 合体**（DRAFT→REVIEWING 条件更新，并发提交只放行一次；回调 REVIEWING→REVIEWED 语义衔接） |
| MesService | raiseAndon 两侧同修（R-A2/SEC-R26），取 CodeTypes.andon 工厂（禁手拼 CodeRequest） |
| InventoryService | 我的 R26 三段短事务结构 + dev R-A2 ⑤ **AGGREGATE_BATCH 聚合哨兵**过滤合体（回退查询只认 batch_no=AGG 聚合行） |
| ScmService | 需求合并 = **dev 仅 OPEN 可并入 + SEC-R25 CAS 合体**（`.eq(OPEN)` 抢占），恢复 selectById 空值 continue |
| SidebarNode | ROUTE_BY_CODE 并集（system:file + system:agent 两路由） |
| Contracts.vue | dev 字典加 REVIEWING + HEAD 保留 selectedRows（R22 批量） |
| Projects.vue | R22 rules/ref 保留 + dev 表单校准 label-width 70px |
| Supplier.vue | 取 HEAD（后端契约 register(supplierId) 未变，dev 侧名称/信用代码入参为未接线半成品） |
| EngPortal/Inventory/MdmConsole 主文件 | 取 dev-ui 拆分版骨架；dev AI 功能移植进子组件（见 §二） |
| launch_services.py / DEPLOYMENT.md | 取 HEAD 路径+web 启动；部署表 = 3b INTERNAL_KEY 行 + dev Hermes 引擎行合体 |

## 二、AI 功能移植进拆分子组件（R23 拆分与 dev 单体按钮的会师）

- **CountTab（盘点）**：AI 差异归因按钮/方法——**合并时发现已存在**（R23 拆分前两仓内容同步过），零改动
- **MaterialsTab（物料）**：AI 相似候选——同样已存在，零改动
- **MaterialsTab 新增 AGT-03 聚类面板**：聚类按钮+进度条+候选组表（parseNames/startCluster/pollCluster/loadCandidates/decide 五方法移植）+ mounted 预加载候选
- **RecordsTab 新增 AGT-13 日报润色**：内容域按钮 + polishDaily 方法（/ai/draft-daily，降级提示保原语义）

## 三、合并后关键共存验证（merge 时点实测）

- ApprovalService：**mustBeNodeApprover ×4（dev E 类身份校验）+ Objects.equals 装箱比较修复（SEC-R25）双修复共存**，零冲突自动合并
- ai-gateway：HermesAgentEngine/VisionEngine/HermesConfigService/PromptRegistry 全套落位；module-integration ai/：AgentConfigController/AiChatController/MdmClusterController/MdmAiClusterService
- AiChat.vue 两侧内容一致（此前已同步），AgentConfig.vue 面板落位
- 迁移序列：V1-V34（dev-ui 线）+ V35 hermes/V36 ai_chat_menu/V37 menu_resort/V38 mdm_cluster_candidate（dev 线重编号），版本号唯一性校验通过

## 四、机器证明

| 门禁 | 结果 |
|---|---|
| mvn install 全反应堆（测试+装 jar） | **BUILD SUCCESS，surefire 162 tests / 0 failures / 0 errors**（154 存量 + dev 侧 Hermes 网关测试 8），projlife-app.jar / projlife-ai-gateway.jar 23:49 全新产出 |
| 连编译修复记录 | 首轮编译失败三连：①InventoryService 冲突解决引入重复闭合对（resolve3 与共用区各出一对）；②ScmService 替换尾部少一级闭合（continue 语义替代 if 包裹后残留 `}`）；③BusinessScanTasks.replenishLockOverdue 双侧各挂一份自动合并成重名——保留 dev-ui @SchedulerLock+enabled 门控版 |
| deep-audit-acceptance.py 16 断言 | **PASS 16/16**——D5 口径升级：confirmInvoice 合并 dev APPLIED 前置校验后 CAS 条件 `.ne(CONFIRMED)→.eq(APPLIED)`（更强语义），断言同步适配 |
| verify-spec / uid-acceptance | PASS / PASS（存量门禁零回潮） |
| vite build | ✓ 6.79s，主包 141KB（element-ui 独立 chunk 分离保持） |

## 五、运行态注意事项（合并后首次启动）

- **job-runner 凭据**：InternalJobInvoker 默认值已清空——launch_services.py 已补 **job 启动项**（env 注入 `PROJLIFE_JOB_SYSTEM_USERNAME=job-runner / PROJLIFE_JOB_SYSTEM_PASSWORD=12345678`，V32 种子密码口径；`python scripts/launch_services.py job` 按需拉起，all 亦含）
- **AI 引擎**：网关重启后 `/ai/v1/health` 应报 `mode=HERMES`——WSL Hermes 服务 + LM Studio 沿用 dev 线已配置态
- **MySQL live 对账**：dev 线 V25-V28 内容此前已直导共享 MySQL（menu/permissions/mdm_cluster_candidate）；重编号 V35-V38 在 flyway_schema_history 中不存在——若开发态 Flyway 启用会重放，四文件均为 INSERT IGNORE 幂等口径（V27 明示），重放无害；生产部署前核对 history

## 六、运行态重启实录（2026-11-22）

- 勘测：8080/8090 旧进程（合并前代码）在跑 → taskkill；8088 已停；WSL hermes-gateway **active** ✓；LM Studio :1234 三模型在线（e2b/e4b/nomic）✓
- `python scripts/launch_services.py all` 分离拉起 api/gateway/web/**job**（新增项）四进程
- **闭环验证全过**：
  - login `admin@demo/12345678` code=0（V32 种子密码口径）
  - `GET :8090/ai/v1/health` → **`{"mode":"HERMES","status":"UP","model":"google/gemma-4-e2b"}`**（旧 mock 遗留正式终结）
  - `POST /api/v1/ai/chat` 实测 → **`isMock:false, engine:hermes, status:SUCCESS, agentDurationMs:16200`**，sessionId 随响应返回（会话记忆可用）
- **launch_services.py 两处修复**：①web 项 cwd 指向 projlife-web/ 子目录（根目录 npm run dev 无 package.json 静默退出）；②job 项 env 注入（同 §五）
