# SPRINT-R31 · 摘要功能体系（R31：AI 智能摘要 + 详情页摘要区——不止一个按钮）

> 日期：2026-11-22 ｜ 来源：用户需求扩展（"增加摘要与合同摘要功能，不仅仅只要一个摘要按钮"）
> 前置：R30（列表摘要按钮+弹窗+服务端脱敏）｜ 设计纪律：脱敏贯通 AI 链（载荷复用脱敏后 summary），AI 降级业务不阻塞（规则摘要兜底）。

---

## 一、摘要功能体系全景（R30 + R31）

| 入口 | 形态 | 内容 |
|---|---|---|
| 列表"摘要"按钮（R30） | 弹窗 | 四段结构化概述（基本信息/商务条款/审批与履约） |
| 摘要弹窗"AI 生成要点摘要"（R31 新增） | 弹窗内卡片 | Hermes 要点摘要：summary(200 字) + highlights×3 + riskHints + nextActions + confidence |
| 详情页"AI 摘要"按钮 + 摘要区（R31 新增） | 主体信息区第一个 pt-form-section | 同上 AI 卡片；未生成时引导文案 |
| AI 不可用 | 规则摘要兜底 | engine=fallback 标记，要素式拼接（含"商务条款已脱敏"声明） |

## 二、后端

- **AI-018 契约**（PromptRegistry）：合同摘要生成——输入脱敏后要素 JSON，输出 `{summary, highlights[3], riskHints, nextActions, confidence}`；**反编造纪律**："要素里没有的信息一律写'合同未载明'，严禁编造数字"
- **ContractAiService.aiSummary(id)**：载荷=contractService.contractSummary（脱敏后输出复用——**脱敏贯通 AI 链**：无 view_price 调用方的载荷不含金额，AI 输出自然不含）；AI SUCCESS→解析 data Map；异常/DEGRADED/解析失败→`ruleSummary` 规则拼接兜底（engine=fallback，仅使用 brief 中存在的字段，masked 时输出"商务条款已脱敏"）
- **端点**：`GET /api/v1/contract/{id}/ai-summary`（contract:view，复用 Controller 既有 aiService 字段）
- 循环依赖核查：ContractService 不依赖 ContractAiService（单向）✓

## 三、前端

- **ContractDetail.vue**（P5 七区不动顺序——摘要区=区 3 主体信息内部第一个 pt-form-section）：操作区加"AI 摘要"按钮（loading 态）+ AI 卡片（engine 标记/confidence tag/masked tag/要点列表/空态引导文案）
- **Contracts.vue** 摘要弹窗：底部"AI 生成要点摘要"按钮 + AI 卡片（同构组件形态）

## 四、测试（S34，自包含）

| 断言 | 场景 |
|---|---|
| ①端点可达+兜底 | biz@demo/R04：H2 环境 AI 网关不可用 → engine=fallback、summary 非空含合同名+甲乙方、masked=true 透传、规则摘要含"商务条款已脱敏" |
| ②双角色一致 | Administrator：同样可达、摘要非空 |

## 五、机器证明

| 门禁 | 结果 |
|---|---|
| mvn test 全反应堆 | **BUILD SUCCESS，168 tests / 0 failures / 0 errors**（165 存量 + S34×3）；S34 耗时 38.7s=真实 AI 连接尝试→超时→fallback 全路径覆盖 |
| verify-spec / deep-audit / uid-acceptance | PASS / PASS（16/16） / PASS（20 项） |
| vite build | ✓ 6.07s，主包 141KB 保持 |

测试过程修正：S34 首版 nature="AZ" 被 FR-CT-02 拒（性质枚举 XS/CG/KJ——S30 的 AZFWXF 是 businessType 字段，误植到 nature）→ 连锁 9001；修正后全绿。

## 六、取舍与余项

- AI 摘要不落库缓存：变更不敏感场景（ai_call_log 已审计），避免 schema 变更；合同变更后重新生成即可（如需缓存，后续 V 加列 ct_contract.ai_summary）
- 弹窗与详情页 AI 卡片为同构形态（未抽公共组件——两处结构差异足够大，抽组件的收益低于两份模板的维护成本，YAGNI）
- 生产运行态验证（真实 Hermes 生成 AI-018）：需重启后端后真机点按（H2 自动化只覆盖 fallback 路径）
