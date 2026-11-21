# SPRINT-R24 · P2 收尾（空态补齐 + chunk 分离 + 对比度走查 + 架构对账）

> 日期：2026-11-21 ｜ 前置：R23（上帝页拆分 + PtFilterBar 弹性化）

---

## 一、P2-3 空态/加载态补齐 ✅
- Projects ECO 列表弹窗：文字空态 → `PtEmpty`（蓝图风三型 no-data）
- Workbench 最新通知卡：`v-loading` 空 div → 3 行 shimmer 骨架占位（wb-shimmer 1.4s 动画，数据到达后消失）

## 二、P2-1 主包优化——架构对账与安全方案 ✅
- **发现**：意见书建议的 babel-plugin-component 按需引入与本项目 L0 element-neutral 令牌编译架构**冲突**——52 页全量 el-* 模板 + $message/$confirm JS API 混用下，按需引入的 per-component 样式来源会绕过 L0 令牌编译，破坏 14 主题切换。**不做**，单列技术债
- **落地方案**：vite `manualChunks` 将 element-ui（885KB）拆为独立 chunk——主包 index.js 从 1,026KB → **141KB**（-86%），element-ui chunk 仅在升级依赖时变更，业务迭代不再触发全量 vendor 重下（缓存分离收益）
- 主包剩余 141KB = 业务代码 + 请求层 + 路由 + store，符合"业务迭代不拉 vendor"目标

## 三、P2-4 t13 高对比走查 ✅（代码走查 + 离线计算）
- **机制确认**：`data-contrast="high"` 变量重映射（--line/--ink-3/--ink-4/--wm/--scrim/.pl-tag 描边）通用生效于全部 14 主题（含 t13/t14），无需主题级覆写
- **t13 亮态侧栏离线计算**（sidebar-bg #FFFFFF 上）：

| 元素 | 对比度 | 高对比阈值 7:1 | 结论 |
|---|---|---|---|
| sidebar-ink（正文） | 14.86:1 | ✅ | 常规模式已超 7:1 |
| sidebar-ink-2（辅助） | 8.7:1 | ✅ | 同上 |
| ink on hover（sidebar-on 10%） | 13.5:1 | ✅ | — |
| ink on active（sidebar-on 10%） | 13.06:1 | ✅ | — |
| 菜单图标（accent #9AA8F5 on active） | 1.99:1 | —（装饰豁免） | UID-01 §一.4：信息由文字承担（13:1），图标装饰豁免 3:1 |

- **结论**：t13 亮态侧栏常规模式已超高对比阈值（7:1），无需额外覆写；3px 主色指示条（pri-500 on white ≈ 5.5:1）非文本达标
- 意见书担忧的对比度缺口**实证不存在**——侧栏令牌体系（--sidebar-ink 系列）本身即按高对比标准设计

## 四、L2-6 余点对账收口 ✅
| AGT 点 | 状态 | 说明 |
|---|---|---|
| AGT-04 台账归一 | 已有（确定性） | MdProjectService 三重查重 + NameRuleService 名称自动生成 + 三问别名，向导全流程即归一 |
| AGT-05 BOM 校验 | 已有（确定性）+ ECN 台账接线 | BomService 13 条规则 + SPRINT-ORPHAN1 ECN 审批闭环 |
| AGT-17 预警解读 | 已有（AI 助手通道 + CostCenter AI 解读） | 超支预警 AI 解读 + 知识模式 BR 问答覆盖解读场景 |
| AGT-20 智能填单 | 已有（AI-002 提取→确认→预填） | 合同 AI 提取→确认→预填即智能填单闭环 |
| computer-use 驱动 | 待装 | WSL `hermes doctor` 显示依赖未装；装后 AI 助手"动手"档解锁 computer_use 工具集 |

## 五、回归
- vite build ✓（element-ui 独立 chunk 分离，主包 141KB）；mvn test 120/120；verify-spec PASS；uid-acceptance PASS（15 项）
