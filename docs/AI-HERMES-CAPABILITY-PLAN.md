# Hermes Agent 能力调研与「AI 助手」四感官实施规划

> 日期：2026-11-21 ｜ 状态：**调研完成，待确认后排期实施**
> 目标：把 WSL Hermes Agent 的全部可用能力接入「AI 助手」（/ai/chat），安装"耳朵、嘴巴、眼镜、手"
> 方法：CLI 实证探针（非文档推测）——每项结论均有本机实测证据

---

## 一、调研结论：Hermes Agent 实证能力矩阵

### 1.1 调用面（本系统已接入）

`hermes chat --oneshot --cli --format stream-json`（经 wsl.exe，网关唯一出口）。本机 hermes-agent v0.22.5 + ekko-studio 托管 runtime，模型 LM Studio `google/gemma-4-e2b / e4b`（Gemma 多模态家族）+ 嵌入模型 nomic-embed。

### 1.2 CLI 旗标实证（✅=gateway CLI 可用 / ❌=被 gateway 模式禁用 / ⚠️=有条件）

| 旗标 | 状态 | 实测证据 | 规划用途 |
|---|---|---|---|
| `-q` / `--query-file` | ✅ | 全链路已用（base64 载荷通道） | 提问输入 |
| `-m MODEL` | ✅ | 面板可切 e2b/e4b | 模型选择 |
| `--reasoning` / `-t TOOLSETS` / `-s SKILLS` | ✅ | toolsets=memory 已用（token 15.3k→6.3k） | **手**的工具开关 |
| `--max-turns` / `--run-budget` | ❌/❌ | run-budget 报"Unsupported gateway CLI options"（已改 config.yaml 原生键） | 运行预算 |
| `--safe-mode` | ❌ | 强制 OpenRouter 白名单，与 custom/lmstudio provider 冲突 | 移除 |
| **`--resume SESSION_ID`** | ✅ | **实测记忆成功**（新会话报出上一会话暗号"PROTECH-蓝鲸"） | **对话持久记忆** |
| **`--image`** | ❌ | "Unsupported gateway CLI options: --image… use --tui"（native 模式同样拒绝） | **眼镜需另辟通道** |
| `--continue` / `--checkpoints` / `--worktree` | ⚠️ | 未实测（属于会话族） | 备选 |

### 1.3 工具集（"手"的素材清单，hermes tools list 实测）

| 工具集 | 状态 | 对应器官 | 说明 |
|---|---|---|---|
| memory / session_search | ✅启用 | 记忆 | 跨会话记忆+历史会话检索 |
| file / code_execution / terminal | ✅可启用 | **手** | 文件读写/代码执行/终端（WSL 内） |
| computer_use | ⚠️依赖未装 | **手** | doctor 显示 system dependency not met（cua-driver 未配） |
| browser-cdp / a2a | ⚠️依赖未装 | **手**（浏览器） | Chrome DevTools 协议未配 |
| vision | ✅启用 | **眼**（agent 侧分析） | 需输入通道（见 1.4） |
| tts / stt | ✅/✗禁用 | **嘴/耳**（agent 侧） | CLI one-shot 无调用面 |
| skills | ✅启用 | 技能 | 已装 6 项：apikey-image-gen / grok-image-to-video / minimax-image-to-video / hyperframes / markdown-viewer / remotion |
| todo / delegation / cronjob / kanban | ✅ | 编排 | 待办/委派/定时任务/看板（agent 可自主创建 cron） |
| image_gen / video_gen | ✅/✗ | 生成 | 文生图可用；视频生成缺配置 |

### 1.4 视觉通道实测（关键发现）

- **LM Studio 直连视觉 ✅ 成功**：OpenAI `image_url`（base64 data URI）→ gemma-4-e2b 准确读出测试图文字 "PROTECH-2026"（finish=stop，推理 168 tokens）
- **hermes CLI one-shot 视觉 ❌**：`--image` 被 gateway 模式解析器拒绝（0.22.5 限制，仅 --tui 交互界面可用）
- **结论**：眼镜走"网关→LM Studio 直连视觉"专用通道（与 hermes 文本通道并存），或未来 hermes 升级解锁后切回 --image

### 1.5 语音面

- CLI 无 TTS/STT 独立命令（hermes tts 不是命令；STT 工具集当前禁用）
- ekko-studio 平台 UI 自带语音输入/输出（不对外编程）
- **结论**：耳/嘴由**浏览器 Web Speech API** 承担（Chrome zh-CN 语音识别 + speechSynthesis 朗读），零后端成本、即时可用；hermes 侧语音为后续增强

---

## 二、四感官实施规划（分五期，逐期可独立验收）

### P1 会话记忆（"大脑"升级）★ 建议最先做
- **做什么**：每个对话绑定 hermes session——网关 `chat` 通道新增 `sessionId` 参数（空=新建，返回 stream-json 的 session_id 存前端/DB）；后续轮次带 `--resume sessionId` 真记忆续聊，替代现"history 塞载荷"方案
- **改动**：网关引擎 +2 旗标拼装；对话页保存/展示 session；`ai_chat_session` 表（可选，落库会话映射）
- **验收**：跨多轮追问"我刚才说什么"准确召回

### P2 眼睛（图片理解）
- **做什么**：对话页加图片上传/粘贴 → 主应用转 base64 → **网关视觉通道直连 LM Studio**（image_url 多模态，实测可用）→ 识别结果并入回答
- **改动**：AiChat 页上传组件 + 网关 `AI-VISION` 代码（PromptRegistry 视觉提示词 + LM Studio 直连客户端，绕过 hermes 的 --image 限制）+ WSL/Windows 图片落盘路径规范
- **前置条件**：无（已实证）；e4b 模型可面板切换
- **验收**：上传合同扫描件照片 → 提取要素/读出手写编号

### P3 耳朵（语音输入）
- **做什么**：输入框加"按住说话"麦克风按钮 → 浏览器 Web Speech Recognition（zh-CN，Chrome/Edge 内置免配）→ 语音转文字进输入框 → 走正常发送
- **改动**：纯前端 AiChat.vue（~80 行）+ HTTPS 提示（localhost 豁免）
- **风险**：Web Speech 依赖浏览器厂商服务（Chrome 走 Google 云）；Firefox 不支持 → 降级为纯键盘输入

### P4 嘴巴（语音播报）
- **做什么**：回复气泡加"🔊"按钮 + 全局开关 → `speechSynthesis` 朗读 AI 回答（zh-CN 语音，语速可调）
- **改动**：纯前端（~50 行）
- **验收**：点击朗读、可停止

### P5 手（工具执行，分级授权）★ 需安全评审后实施
- **做什么**：对话页加"能力模式"开关三档：
  - **只读（默认）**：`-t memory,session_search`——只回答，不动系统
  - **助手**：`-t memory,session_search,skills,todo`——可建待办/用技能（文生图等）
  - **动手**：`-t memory,session_search,skills,todo,file,code_execution,terminal`——可读写文件/跑代码/操作 WSL 终端；每次开启需管理员面板授权 + 强制 run-budget + 全量 ai_call_log 审计 + 对话页醒目红色标识
- **改动**：网关按面板参数动态拼 `-t`；审计增强
- **前置条件**：computer_use/browser-cdp 需在 WSL 补装 cua-driver（doctor 显示未装）——首期不含
- **风险**：动手模式 = agent 在 WSL 内有执行权 → 必须限额+审计+默认关闭

### P6 生态入口（后续增强，不阻塞四感官）
- 技能调用入口（文生图：上传→生成图回显）
- 定时任务对话式创建（cronjob 工具集："每天 8 点提醒我查库存"）
- 记忆图谱查看（journey）

---

## 三、接口设计要点（网关扩展）

```
POST /ai/v1/chat（主应用 /api/v1/ai/chat 代理）
  body: { question, sessionId?, imageBase64?, mode? }
  网关内部路由：
    imageBase64 非空 → 视觉通道（LM Studio 直连，AI-VISION）
    否则 → hermes 文本通道（--resume sessionId / 新建）
  返回: { status, data:{text|reply}, sessionId, usageTokens, agentDurationMs, confidence }
```

## 四、风险与依赖

| 风险 | 缓解 |
|---|---|
| 手模式误操作 | 默认只读；动手模式双开关（页内+面板）+ run-budget + 全量审计 |
| Web Speech 浏览器兼容 | Chrome/Edge 全支持；Firefox 自动隐藏语音按钮 |
| hermes 升级变化 CLI 旗标 | 引擎拼装集中在一处（buildShell），升级回归跑探针脚本 |
| gemma-4-e2b 视觉质量 | 可面板切 e4b（更强）；扫描件识别准确率验收时实测 |
| LM Studio 直连仅 Windows:1234 | 网关视觉通道走 Windows 侧（网关本就跑在 Windows）✓ 无 WSL 依赖 |

## 五、工作量预估

| 期 | 内容 | 规模 | 依赖 |
|---|---|---|---|
| P1 | 会话记忆 | 0.5 天 | 无 |
| P2 | 眼睛·视觉 | 1 天 | 无（已实证） |
| P3 | 耳朵·语音输入 | 0.5 天 | 无 |
| P4 | 嘴巴·语音播报 | 0.5 天 | 无 |
| P5 | 手·工具分级 | 1 天 + 安全评审 | computer-use 需装驱动（首期不含） |

**建议顺序：P1 → P2 → P3+P4（合并一批）→ P5（评审后）**
