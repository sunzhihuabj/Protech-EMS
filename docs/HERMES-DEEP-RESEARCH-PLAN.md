# Hermes Agent 深度调研与 ProjLife 全量融合规划（V2）

> 日期：2026-11-21 ｜ 状态：深度调研完成，规划待确认
> 方法：hermes CLI 全命令族探针（20+ 子系统逐个实测）× ProjLife 18 模块开发现状 × 设计方案 AGT-01~20 能力点 三方对照
> 前版关系：AI-HERMES-CAPABILITY-PLAN.md（四感官规划）**并入本规划作为 L1 对话层**，本版扩展为三层全量架构

---

## 一、Hermes Agent 全能力清单（本机 v0.22.5 实证）

### 1.1 核心引擎
| 能力 | 命令/机制 | 实证状态 | ProjLife 用途 |
|---|---|---|---|
| 一次性对话 | `chat --oneshot --cli --format stream-json` | ✅ 已接入（网关唯一出口） | AI 助手/业务内嵌 AI |
| **会话持久记忆** | `--resume SESSION_ID` | ✅ 实测跨会话召回暗号 | 对话页真记忆 |
| 多模态视觉 | `chat --image` | ❌ gateway CLI 禁用；**LM Studio 直连 ✅**（image_url 实测读出图中文字） | 合同扫描件/现场照片 |
| 思维链控制 | config `chat_template_kwargs` / reasoning 档位 | ✅ | 延迟/质量平衡 |
| **MOA 多模型聚合** | `moa configure`（多模型并行+聚合回答） | ✅ 命令族在位 | 关键决策双模型交叉验证（合同评审） |
| **Fallback 供应商链** | `fallback` 子命令 | ✅ 在位 | NVIDIA 停摆教训的自动切换 |
| 工具集 29 项（17 启用） | `tools list/enable/disable` | ✅ 逐项在位 | "手"的分级授权素材 |

### 1.2 工具与技能（"手"的全清单）
- **启用中**：memory、session_search、file、code_execution、terminal、skills、todo、vision、image_gen、tts、connections、clarify、delegation、cronjob、computer_use(未配驱动)
- **已装技能 6 项**：apikey-image-gen、grok/minimax-image-to-video、hyperframes、markdown-viewer、remotion
- **技能市场**：`skills search` 可查 hub（社区技能包），`skills install` 可装；**curator 后台自动养护**（审查/合并/归档自建技能）
- **安全网**：**checkpoints 影子 git**（write_file/patch/terminal 前自动快照，可回滚）+ **approvals 危险命令审批**（allowlist 从历史批准中挖掘，渐进放行——与"渐进自主"设计同构）

### 1.3 自主编排子系统（最深的能力层）
| 子系统 | 能力 | ProjLife 映射 |
|---|---|---|
| **cron**（定时任务引擎） | create/pause/run/history/incidents——**agent 可自主创建定时任务**（跑提示词/webhook） | 个人助理层："每天 8 点汇总昨日入库异常"（企业级定时仍归 projlife-job） |
| **kanban + swarm**（SQLite 任务板） | 任务卡原子领取/依赖/多 profile **swarm 并发执行**/评审流/request-changes | **批量批处理编排**：物料归一聚类（2457 条清洗）可拆卡给 swarm 并发跑 |
| **delegation** | 会话内委派子 agent | 复杂问题拆解 |
| **webhook（动态订阅）** | 外部事件→agent 触发 | T+ 对账异常推给 agent 归因 |
| **gateway messaging** | Telegram/Discord/Slack/WhatsApp/**微信**/Signal + `send`（免 LLM 直推） | 通知备用通道（钉钉为主） |
| **peer** | 跨机 bot 互联 | 多站点协同（远期） |
| **memory/journey** | 记忆图谱+技能成长时间线 | 组织知识沉淀可视化 |
| **projects/worktree** | 命名工作区+git worktree 隔离 | agent 干活沙箱 |
| **portal/egress/secrets** | Nous 登录/出网防火墙/Bitwarden+1Password 密钥 | 企业密钥治理（远期） |

### 1.4 限制清单（实证）
- `--image`/`--run-budget`/`--safe-mode` 在 gateway CLI 被拒（run-budget 已用 config 原生键绕过）
- computer_use/browser-cdp/a2a 需补装驱动（doctor：system dependency not met）
- STT 工具集默认禁用；TTS 是 agent 侧能力（CLI 无独立命令）
- Skills Hub 未初始化（可 `hermes skills list` 引导）

---

## 二、ProjLife 现状对照（结合开发情况）

**已实现**：AI 网关单引擎（Hermes 文本 one-shot）｜AI 助手对话页（无记忆/无视觉/无语音/只读）｜Agent 接入对外开放（12 能力+HMAC）｜业务内嵌 AI-001 风险/AI-002 抽取/AI-009 合规｜配置面板热调参。

**设计方案 AGT-01~20 能力点完成度：3/20**（AGT-01 合同提取≈AI-002、AGT-02 风险≈AI-001、AGT-07 齐套为确定性实现）——**17 个能力点待落地**，其中 Hermes 原生能力可直接加速 5 个（见下表）。

---

## 三、重新规划：三层 Agent 融合架构

```
L1 对话层（AI 助手页，全员入口）      —— 四感官：记忆/眼/耳/嘴/手（分级）
L2 内嵌层（业务流程 AI 点）          —— AGT-01~20 逐点落地（PromptRegistry 契约化）
L3 自主层（平台级编排）              —— swarm 批处理/cron 助理/通知通道/MOA 复核/fallback 链
```

### L1 对话层（继承前版四感官规划，微调）
P1 会话记忆（--resume）→ P2 眼睛（LM Studio 直连视觉通道）→ P3 耳朵（Web Speech）→ P4 嘴巴（speechSynthesis）→ P5 手（三档分级：只读/助手/动手，checkpoints+approvals 兜底）

### L2 内嵌层：17 个 AGT 能力点落地顺序（按业务价值×实现成本排序）

| 批次 | 能力点 | Hermes 加持点 | 落点 |
|---|---|---|---|
| L2-1 | **AGT-03 主数据查重聚类**（物料归一，设计方案 §9.2 承诺） | **kanban swarm 批处理**：2457 条物料拆卡并发聚类→候选合并组→工艺部确认→新旧码映射 | MdmConsole + 治理工单 |
| L2-2 | **AGT-18 知识问答 RAG** | memory/session_search 先行 + 制度文档投喂（pgvector 远期） | AI 助手页"知识模式" |
| L2-3 | AGT-13 日报草稿 / AGT-14 周报 | 任务/工时数据→提示词契约→草稿卡片采纳制 | EngPortal/Projects |
| L2-4 | AGT-15 会议纪要解析 | KB1 纪要骨架 + AI 结构化（行动项提取） | /kb/meeting |
| L2-5 | AGT-16 ChatBI | 只读 SQL 白名单 + 指标目录 16 项（KPI1 已建） | AI 助手"数据模式" |
| L2-6 | AGT-04 台账归一 / AGT-05 BOM 校验增强 / AGT-06 物料模糊匹配 / AGT-10 盘点归因 / AGT-17 预警解读 / AGT-19 报表解读 / AGT-20 智能填单 | 各业务模块按 PromptRegistry 契约逐点补 | 逐模块切片 |
| L2-7 | AGT-08 缺料请购 / AGT-11 呆滞预警 / AGT-12 分级审批 | 确定性逻辑为主，AI 仅建议（已部分实现） | scm/inv |

### L3 自主层（平台级，四项）
| 项 | 内容 | 前置 |
|---|---|---|
| L3-1 swarm 批处理框架 | 网关新增"批量任务"通道（拆卡→swarm→汇总） | L2-1 首个用例 |
| L3-2 通知通道扩展 | hermes `send` 作为钉钉备用（免 LLM 直推 IM） | 钉钉凭据 |
| L3-3 MOA 交叉验证 | 合同评审双模型并行+聚合 | LM Studio 第二模型（e4b 已在） |
| L3-4 fallback 供应商链 | NVIDIA→本地 自动切换 | provider 配置 |

---

## 四、实施批次建议（结合当前冲刺节奏）

| 批次 | 内容 | 价值 | 预估 |
|---|---|---|---|
| **第一批** | L1 四感官全量（P1 记忆/P2 眼/P3 耳/P4 嘴/P5 手分级） | 对话体验完整 | 2.5~3 天 |
| **第二批** | L2-1 物料查重聚类（swarm）+ L2-2 知识问答 | 兑现设计方案核心承诺 | 2 天 |
| **第三批** | L2-3~L2-5（日报/纪要/ChatBI） | 业务嵌入面铺开 | 2 天 |
| **第四批** | L3 平台级（通知/MOA/fallback）+ L2-6 其余能力点 | 自主性 | 2~3 天 |
| 持续 | L2-7 确定性增强 | — | 随业务切片 |

## 五、安全红线（贯穿所有批次）
- Agent 无匿名调用：全部经网关，ai_call_log 全量审计（保留 2 年）
- L1 动手模式默认关闭；开启=页内开关+面板授权双因素；checkpoints 快照可回滚
- 敏感数据出网脱敏（BR-AI 口径不变）；公网供应商密钥仅存 WSL .env
- 写操作类 AGT（08/12）保持确定性代码实现，AI 只出建议——Never 级红线不破
