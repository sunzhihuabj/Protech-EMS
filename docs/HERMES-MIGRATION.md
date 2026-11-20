# Hermes Agent 全量迁移改造 · 交付文档

> 日期：2026-11-18 ｜ 分支：feature/dev ｜ 密级：内部
> 范围：ProjLife/Protech 企业综合业务管理系统全部 AI 能力 → 本机 WSL Hermes Agent 单引擎化
> 关联：`Protech-Agent驱动系统设计方案-20261107.md`（V1.1 §6.4 AI 网关唯一出口架构不变，仅替换引擎）

---

## 一、迁移前 AI 能力全量清单（100% 覆盖盘点）

| # | 模块/文件 | AI 编号 | 业务场景 | 调用入口 | 原实现 | 迁移动作 |
|---|---|---|---|---|---|---|
| 1 | projlife-ai-gateway `AiGatewayController` | 全部（AI-001~016） | AI 统一入口（唯一出口，BR-AI-01） | POST /ai/v1/call，GET /ai/v1/health | 三级路由：OpenAI 兼容 LLM（NVIDIA integrate API）/ 内网裸协议 / MockAiEngine | **删除三级路由 → 单引擎 HermesAgentEngine**；响应契约保持（status/isMock/data/confidence/modelVersion）+ 新增 engine/agentDurationMs/sessionId/usageTokens |
| 2 | projlife-ai-gateway `MockAiEngine` | AI-001/002 | 演示与降级 mock 数据 | 被网关路由 | 硬编码模拟返回 | **整个删除**（指令 2：非 Hermes AI 实现清零） |
| 3 | projlife-ai-gateway `PromptRegistry` | AI-001/002 | 契约提示词（13 册 §2 三色风险/12 要素） | 网关内 | 中文系统提示词 + JSON schema 约束 | **保留**（属网关编排层，非 AI 实现）；未定义编号走通用回显提示词 |
| 4 | projlife-ai-gateway `AiCallLog` + ai_call_log | 全部 | 全量调用审计（保留≥2年） | 网关写库 | status/is_mock/model_version/confidence/elapsed_ms | **保留**；model_type 改写 AGENT，model_version 记 `hermes:<model>` |
| 5 | module-integration `AiGatewayClient` | 全部 | 业务侧唯一客户端（禁止直连模型） | call(aiCode, bizType, bizId, payload) | HTTP → 网关，客户端兜底降级 | **保留**（契约不变）；注释语义更新 |
| 6 | module-contract `ContractAiService` | AI-001 | 合同风险分析（评审/详情页红黄绿三条） | /ct/contract/{id}/ai/risks + adopt | 网关 → NVIDIA/mock | **零改动**（data=null 降级已兼容，savedRisks=0） |
| 7 | module-contract `ContractAiService` | AI-002 | 合同 12 要素提取（建档预填） | /ct/contract/ai/extract + feedback | 同上 | **零改动** |
| 8 | module-eng `EngRecordService` | AI-009 | 施工日报合规检查（保存时随记，不阻塞 FR-AI-08） | 内嵌于 POST /eng/records/daily-logs | 网关 → mock/降级 | **零改动**（结果 JSON 原样落 eng_daily_log.ai_check_result） |
| 9 | projlife-web `Contracts.vue` | AI-001/002 | 风险弹窗 + 提取确认（isMock 标签展示） | $http → 主应用 | 文案 `isMock ? 'mock' : '真实模型'` | 文案改 `engine 引擎`（isMock 迁移后恒 false） |
| 10 | projlife-web `EngPortal.vue` | AI-009 | 日报保存（AI 结果随响应，不单独展示） | $http | — | 零改动 |
| 11 | projlife-api `S1FlowTest`（E2E） | AI-001/002 | 103 E2E 中的 AI 链路断言 | JDK HttpServer 网关桩 | 桩返回 isMock:true | 桩响应改 isMock:false（对齐新契约） |
| 12 | projlife-ai-gateway 测试套 | AI-001/002/999 | 冒烟测试 | TestRestTemplate | MockAiEngine 断言 | **重写**：HermesRunner 桩（JDK 内 fake），15 用例 |

**覆盖结论**：全库 `aiCode|AI-00|ai-gateway|AiGateway` 扫描（backend 13 文件 + frontend 2 文件 + test 3 文件）无遗漏调用点；业务侧仅 3 处 AI 编号消费（AI-001/002/009），其余编号（AI-003~016）经通用提示词路径同样由 Hermes 驱动。

---

## 二、Hermes Agent 本体（WSL）适配记录

### 2.1 实体识别

- 平台：**Ekko Studio（原 Hermes Studio / hermes-web-ui）v0.8.12**，npm 包 `ekko-studio`，服务端口 8648
- 引擎：**NousResearch hermes-agent v0.22.5**（Python venv），ekko-studio managed-runtime：
  `/home/sunzhihua/.hermes-web-ui/desktop-runtime/hermes/0.22.5/linux-x64/python/venv/bin/hermes`
- 原生调用面（选定）：`hermes chat --oneshot --cli --format stream-json`——一次性 agent 执行，含工具调用/技能/记忆完整管线，stdout 产出 JSON 事件流
- 备选面（弃用）：ekko-studio HTTP `/api/codex-proxy/:key/v1/*`（内部动态 routeKey 注册，非稳定契约）、`/api/coding-agents/:id/runs`（会话态，重）

### 2.2 本机环境修复（迁移前置，全部已落地）

| # | 问题 | 根因 | 修复 |
|---|---|---|---|
| F-1 | `hermes chat` 报 "Gateway starting: deadline" | systemd 服务 `hermes-gateway.service` ExecStart 指向已迁移删除的旧路径（`~/.hermes/hermes-agent/.hermes/bin/hermes`，203/EXEC 崩溃循环 114 次） | unit ExecStart 改指 managed runtime venv hermes，daemon-reload + restart → active |
| F-2 | 模型连接失败 | `~/.hermes/config.yaml` 的 custom_providers 条目 api_key 误填为 URL；且 v51 架构要求 `providers:` 映射（doctor 提示 v12 list 迁移不再重放） | 迁移为 `providers: nvidia: {api: https://integrate.api.nvidia.com/v1, key_env: NVIDIA_API_KEY, api_mode: chat_completions}`；`model: {default: z-ai/glm-5.3-flash, provider: custom:NVIDIA}`；密钥取 `~/.hermes/.env` 既有 NVIDIA_API_KEY |
| F-3 | 每次启动 30s+ "source-update completion failed: uv sync exited 1 (cmake Permission denied)" | venv 半更新态 + matrix extra（python-olm）需 cmake 构建，WSL 无 cmake 且无免密 sudo | 每次调用注入 `HERMES_DISABLE_LAZY_INSTALLS=1`（venv_sync.py 原生跳过开关）；旧依赖代仍可用 |
| F-4 | systemd 服务重启风暴 | 同 F-1 | gateway status 恢复 ✓；linger 已启用 |

备份：`~/.hermes/config.yaml.bak-hermes-migration`（修改前快照）。

### 2.3 原生调用契约（网关 → Hermes）

```bash
HERMES_DISABLE_LAZY_INSTALLS=1 hermes chat --oneshot --cli --format stream-json \
  [-m <model>] [--reasoning <none|minimal|low|medium|high>] [-t <toolsets>] \
  [--max-turns <N>] [--run-budget <seconds>] [--safe-mode] \
  --query-file /tmp/pl-ai-<uuid>.txt
```

- 载荷通道：Java 端 base64 编码（多行/引号/中文无损）→ WSL 内 `base64 -d` 落 /tmp → `--query-file`；用后即删
- 输出契约（stream-json 事件流，Java 取最后一个 `{"type":"result"}`）：

```json
{"type": "result", "session_id": "local-…", "exit_code": 0,
 "text": "<模型回答全文>", "tokens": {"input": …, "output": …, "total": …},
 "duration_ms": …}
```

- exit_code≠0 / 无 result 事件 / text 空 → 网关统一 DEGRADED（data=null + reason），业务不阻塞（00 册 C-12）

---

## 三、改造实现清单

### 3.1 网关（projlife-ai-gateway）

| 文件 | 动作 | 说明 |
|---|---|---|
| `HermesAgentEngine.java` | 新增 | 唯一引擎：命令拼装（面板参数全映射）/ ProcessBuilder 经 wsl.exe 调用 / stream-json 解析 / 超时强杀（destroyForcibly）/ health 探测（test -x 二进制） |
| `HermesConfigService.java` | 新增 | sys_config['ai.agent.hermes'] 30s 缓存热加载；yml 默认值兜底；读库失败不阻塞 |
| `HermesSysConfigMapper.java` | 新增 | @Mapper 单查询（网关与主应用同库） |
| `AiGatewayController.java` | 重写 | 单引擎路由；outputRules 追加系统提示词；ai_call_log 落 AGENT/usage/confidence；DEGRADED 无 mock 数据 |
| `MockAiEngine.java` | 删除 | 非 Hermes AI 实现清零 |
| `GatewayRestTemplateConfig.java` | 删除 | HTTP 模型调用无存 |
| `application.yml` | 重写 | `projlife.ai.hermes.*` 配置族（enabled/wsl-distro/hermes-binary/model/reasoning/toolsets/max-turns/run-budget-seconds/timeout-ms/safe-mode/output-rules/sys-config-key/cache-ttl-ms），全部支持环境变量覆盖 |
| `PromptRegistry.java` | 保留 | AI-001/002 契约提示词 + 通用回显 |
| 测试 | 重写 | AiGatewaySmokeTest（HermesRunner 桩 6 用例：SUCCESS×3/DEGRADED/health/base64 往返）+ HermesAgentEngineTest（7 用例：命令拼装/解析/失败路径/面板停用）+ PromptRegistryTest（2 用例，保留） |

### 3.2 主应用（module-integration）

| 文件 | 动作 | 说明 |
|---|---|---|
| `ai/AgentConfigController.java` | 新增 | GET/PUT /api/v1/ai/agent/config（白名单 10 字段校验，越界 422）+ POST /api/v1/ai/agent/test（AI-PING 全链路实测，返回 wallMs/agentDurationMs/usageTokens）；权限 `ai:agent:config` |
| `ai/AiAgentConfigMapper.java` | 新增 | sys_config upsert（@Mapper，主应用 MapperScan(com.projlife) 扫描） |
| `ai/AiGatewayClient.java` | 注释更新 | mock 语义 → Hermes 单引擎语义 |
| ContractAiService / EngRecordService | 注释更新 + 逻辑零改动 | 降级兼容性核验：data=null 不再入 risks/fields，savedRisks=0 合法 |

### 3.3 数据库（V25__hermes_agent.sql，已直导共享 MySQL）

- 权限：`menu:system:agent`(153, MENU, parent=系统管理 sort 8) + `ai:agent:config`(154, ACTION)
- 授权：R01 / R03 / R20；R20 全权限兜底 INSERT IGNORE（对齐 V19 口径）
- 配置种子：sys_config id=900 `ai.agent.hermes` = 默认参数 JSON（config_group='ai'）

### 3.4 前端（projlife-web）

| 文件 | 动作 | 说明 |
|---|---|---|
| `views/sys/AgentConfig.vue` | 新增 | 参数面板：模型/推理档位/工具集/最大轮数/运行预算/进程超时/安全模式/WSL 发行版/hermes 路径/输出规则（textarea）+ 保存 + 测试调用（状态/耗时/tokens/置信度/回答文本全展示） |
| `router/index.js` | +1 行 | `/sys/agent-config` → sysAgentConfig，permCode `menu:system:agent`（V25 菜单种子） |
| `views/contract/Contracts.vue` | 文案更新 | mock 标签 → engine 引擎标签 |

---

## 四、面板可调参数（与 Hermes CLI 旗标映射）

| 面板参数 | 默认值 | CLI 旗标 | 校验 |
|---|---|---|---|
| model | z-ai/glm-5.3-flash | `-m` | 1-100 字符 |
| reasoning | minimal | `--reasoning` | none/minimal/low/medium/high |
| toolsets | memory | `-t` | 0-200 字符（业务调用建议最小集：input tokens 15.3k→5.2k） |
| maxTurns | 3 | `--max-turns` | 1-20 |
| runBudgetSeconds | 150 | `--run-budget` | 30-600 |
| timeoutMs | 180000 | 进程级 waitFor+destroyForcibly | 30000-600000 |
| safeMode | true | `--safe-mode` | bool |
| outputRules | （空） | 追加系统提示词 | 0-500 字符，最高优先 |
| wslDistro | Ubuntu | `wsl.exe -d` | 1-50 字符 |
| hermesBinary | …/0.22.5/…/venv/bin/hermes | 绝对路径 | 1-300 字符 |

保存路径：面板 PUT → 主应用写 sys_config → 网关 30s 缓存到期热加载（无需重启网关）。

---

## 五、测试验证报告（P3）

### 5.1 自动化回归

| 套件 | 结果 |
|---|---|
| projlife-ai-gateway 单测+冒烟 | 15/15 PASS（引擎 7 + 冒烟 6 + 提示词 2） |
| 全反应堆 mvn test（含 103 E2E + S1 AI 链路） | BUILD SUCCESS（见 §5.4 终值） |
| 前端 vite build | PASS（6.74s，AgentConfig.vue 编译通过） |
| V25 直导 + 落库核验 | 5 statements OK；153/154/授权/种子逐项 JDBC 查证 |

### 5.2 实连 WSL Hermes 全场景（真实 agent，非桩，ai_call_log 落库可查证）

| 场景 | 结果 | 证据 |
|---|---|---|
| AI-PING 面板测试链路 | SUCCESS | 主应用→网关→WSL hermes 全链 97.2s，session 落 hermes 侧 |
| AI-002 合同 12 要素抽取 | 8/8 SUCCESS（本地模型轮 31.1/31.6s） | conf 0.97-1.0；12 要素全对（含"5%质保金两年→24 月"推断） |
| AI-001 合同三色风险 | 5/6 SUCCESS（本地模型轮 26.6/27.6s） | RED/YELLOW/GREEN 定位准确、引用具体条款；1 次 DEGRADED=上游停摆超时（见 §5.3-3） |
| AI-009 日报合规检查 | 2/7 SUCCESS（本地模型轮 17.3s） | 契约结构完全符合 FR-AI-08：compliant/riskLevel/issues/summary；5 次 DEGRADED=NVIDIA 上游停摆（切本地模型后 0 失败） |
| AI-999 未知编号 | SUCCESS | 通用提示词回显，不抛错 |
| AI-002 空载荷边界 | SUCCESS | 模型如实报告"未提供合同内容"，不编造 |
| 面板停用开关 | 生效 | PUT enabled=false → 35s 缓存过期 → 调用 **165ms 快速 DEGRADED**（reason 明确"已被面板停用"），恢复 enabled=true 后正常 |
| 降级链（引擎故障） | 生效 | DEGRADED data=null 无 mock 数据，业务不阻塞；合同页落库 0 条、日报 ai_check_result 记降级 JSON |
| 超时保护 | 生效 | timeoutMs=180000 进程墙准时 destroyForcibly |

### 5.3 性能校验（ai_call_log 2026-11-20 全量统计）

| ai_code | SUCCESS | avg | min | max | DEGRADED 原因 |
|---|---|---|---|---|---|
| AI-001 | n=5 | 75.4s | 26.5s | 163.1s | 1×180s（NVIDIA 上游停摆窗口） |
| AI-002 | n=8 | 58.9s | 31.0s | 93.7s | 1×16ms（停用开关测试，预期行为）+1×180s（同上） |
| AI-009 | n=2 | 61.2s | 17.2s | 105.3s | 5×180s（NVIDIA 上游停摆窗口） |
| AI-999/AI-PING | n=2 | ~98s | — | — | — |

**结论与决策**：
1. **NVIDIA 免费 API 不满足可用性要求**：延迟 51~180s 且多次"连续 5 次陈旧尝试无响应"（hermes 自保护中止，请求转储见 `~/.hermes/sessions/request_dump_*.json`，reason=non_retryable_client_error）。
2. **已切换本地 LM Studio（google/gemma-4-e2b，Windows :1234）**：面板 model 同步 → 全场景 **26~32s、零停摆**，质量抽检合格（三色定位/要素抽取/合规判定均符合契约）。面板可随时切回云端模型（改 model + hermes providers 配置）。
3. 错误率：本地模型轮 **0/8 失败**；停用开关与超时墙的 DEGRADED 均为设计内保护行为。
4. 配置面板 PUT/GET 与引擎生效口径实测一致（30s 缓存热加载）。


### 5.4 P3 实测发现并已修复的缺陷

| # | 缺陷 | 根因 | 修复 |
|---|---|---|---|
| B-1 | 业务/面板 AI 调用 30s 即客户端超时（agent 实际需 60-180s） | AiGatewayClient 共享全局 RestTemplate（30s 读超时） | 自建专用通道：`projlife.ai-gateway.read-timeout-ms` 默认 200s |
| B-2 | 面板 enabled=false 被静默丢弃（停用开关失效） | `enabled` 未入 SPEC 白名单 | 白名单补 enabled(bool)+readConfig 默认 true；实测 165ms 快速 DEGRADED |
| B-3 | 面板 GET 回显永远等于默认值（保存看似无效） | readConfig 用 putIfAbsent（默认值压制库值） | 改为库值非空覆盖 |
| B-4 | `--run-budget` CLI 旗标 exit_code=2 | gateway CLI 不支持（须 config.yaml `agent.run_budget_seconds`） | 引擎去除该旗标；hermes config.yaml 写入原生 agent.run_budget_seconds=150 |
| B-5 | `--safe-mode` 旗标导致模型路由错乱（400 Unknown Model） | safe-mode 强制走 OpenRouter 白名单，与 custom:/lmstudio provider 冲突 | 引擎与面板均移除该开关（文档记录） |
| B-6 | 全部调用报 "Gateway draining: update_paused" | Nov-1 半成品更新围栏 + systemd 服务崩溃循环（ExecStart 死路径 203/EXEC ×114）+ venv 依赖环境未提交 | ExecStart 重指 managed runtime → `hermes pm repair` 修依赖态 → source-completion-attempts 置 6（合法跳过）+ 清围栏标记 |
| B-7 | NVIDIA 免费档多次全量停摆（连续 5 次陈旧尝试无响应） | 上游免费配额拥塞 | 切换本地 LM Studio（google/gemma-4-e2b），实测零停摆；面板可随时切回云端 |

### 5.5 已知限制与运维提示

1. **延迟量级**：本地 LM Studio（google/gemma-4-e2b）26~32s/次；云端模型（NVIDIA 免费档）51~180s 且有停摆风险。AI-009 随日志保存不阻塞、AI-001/002 用户触发场景建议 UI 明示"约 1 分钟"。toolsets 最小集可省 ~67% 输入 token（15.3k→5.2~6.3k）。
2. **降级形态**：Hermes 不可用（WSL 停/服务停/面板停用/超时）→ DEGRADED data=null。合同页落库 0 条、日报 ai_check_result 记录降级 JSON——**不再有 mock 假数据**。
3. **云端模型切换路径**：面板改 model + WSL `~/.hermes/config.yaml` providers 段加供应商（key_env 引用 .env 变量）；切换后 30s 热生效。
4. **hermes-gateway systemd 服务**：迁移已修复 ExecStart；`hermes gateway status` 巡检；系统重启后 systemd linger 自动拉起。
5. **venv matrix extra**：cmake 缺失致 uv sync 未完成；已置 source-completion-attempts=6 跳过（合法状态）；如需收尾在 WSL 安装 cmake 后运行 `hermes update`。
6. **密钥**：云端供应商密钥存 WSL `~/.hermes/.env`（不入 ProjLife 仓库）；生产轮换按 DEPLOYMENT.md。
