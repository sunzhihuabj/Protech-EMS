# SPRINT-R30 · 合同摘要（R30：列表"摘要"按钮 → 一屏概述 + 服务端字段级脱敏）

> 日期：2026-11-22 ｜ 来源：用户需求（合同列表操作列应有"摘要"按钮，点击进入合同摘要内容，注意脱敏）
> 设计纪律：深而不大——复用既有脱敏基建（BR-06/A-07 服务端置 null 唯一形态、contract:view_price 权限码、assertVisible 归属校验、ContractRelatedService 聚合），不造第二套脱敏形态。

---

## 一、后端（服务端脱敏收口）

- **端点**：`GET /ct/contract/{id}/summary`（`contract:view`）——摘要骨架人人可看，金额组字段级控权
- **ContractService.contractSummary(id)** 四段聚合：
  - A 基本信息（非敏感）：编号/名称/性质/状态/甲乙方/币种/签订日/履行起止/质保/交货地/冻结标记
  - B 商务条款（脱敏组）：amount/taxRate/paymentTerms/invoicedSum/receivedSum——**无 `contract:view_price` 时全 null + 顶层 masked=true**（A-07 唯一形态：服务端置 null，不出现"有值前端藏"第二形态）；有权限时累计开票=发票(≠REJECTED) SUM、累计回款=回款(CONFIRMED) SUM
  - C 关联统计：ContractRelatedService.related（项目/发票/收款计划三段同源口径）
  - D 审批态：ApprovalService.findByTarget(CONTRACT_REVIEW) → approvalNo/status/currentNode/totalNodes
- **归属校验**：dataScopeGuard.checkByOwner（assertVisible 同口径，SELF/DEPT 档不越界）
- **权限分布实证（JDBC）**：contract:view_price(perm 49) 仅 Administrator(R20)/fin@demo(R15)——biz@demo(R04)/admin@demo(R01) 均无，天然对照组

## 二、前端（Contracts.vue）

- 操作列**第一位置**加"摘要"（全状态可用，无 v-if）
- 摘要弹窗 720px：基本信息/商务条款/审批与履约三组 el-descriptions；脱敏渲染 `sAmt()`（null→`***`）与 masked 提示条（el-alert："当前角色无金额查看权限，商务条款已脱敏"）；请求走 `this.$http`（页面惯例）

## 三、测试（S33，自包含造数模式）

| 断言 | 角色 | 结果 |
|---|---|---|
| ①金额组有值 | Administrator/R20（contract:view+view_price 双持） | amount>0 + masked=false + 名称回读 |
| ②金额组全 null | biz@demo/R04 | amount/taxRate/paymentTerms/invoicedSum/receivedSum 全 null + masked=true；contractName/status 不受影响 |
| ③骨架可达 | biz@demo | contract:view 即可调（金额组被脱敏但摘要本身不拒） |

**测试过程两次锚点修正（各有业务认知收益）**：
- 首版用 fin@demo/R15 作"有值对照组"→ 2002 缺 contract:view——**R15 是"持币不看账"角色**（仅 view_price 无合同台账权），对照组必须是双权限的 R20
- 首版断言 contractNo 非空 → null——**DRAFT 草稿未走用印取号，编号空是正确业务形态**（列表"（未用印）"占位同源口径），删除该断言
- API 前缀误植：`/api/v1/contract`（`/ct` 是前端路由不是 API 前缀），首跑 404 定位后修

## 四、机器证明

| 门禁 | 结果 |
|---|---|
| mvn test 全反应堆 | **BUILD SUCCESS，165 tests / 0 failures / 0 errors**（162 存量 + S33×3） |
| verify-spec / deep-audit | PASS / PASS（16/16） |
| vite build | ✓ 6.06s，主包 141KB 保持 |

## 五、设计取舍记录

- 摘要=弹窗非跳详情页：详情页（P5 七区）承载完整业务操作；摘要是"快速概述"轻入口，两者互补
- related 三段明细载荷保留但弹窗未展开（明细入口在详情页第 7 区，摘要只做计数级概述的预留位）
- 审批链仅展示状态与节点进度（节点明细在详情页第 7 区）
