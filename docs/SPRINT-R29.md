# SPRINT-R29 · UI 深度整改（R29-UI：真实渲染审计 + 对比度全矩阵 + 动效可达性）

> 日期：2026-11-22 ｜ 前置：R28（双线合一）｜ 方法：用户四问框架第二轮，靶心=UI
> 与 R21-R24 的本质区别：R21-R24 全部来自 codebuddy 意见书（已整理素材）+源码走查+离线数学；本轮以**浏览器真实渲染**与**全主题配对矩阵**为原始素材，源码走查只是修复手段。

---

## 一、四问 → 落地对照

| 问 | 落地 |
|---|---|
| (1) 专家会做而没人要求 | 真实渲染 DOM 审计（a11y 树/焦点态/computed style）、全主题对比度矩阵（不止 t13 侧栏 4 对）、动效可达性（prefers-reduced-motion）、键盘焦点环、表格数字等宽 |
| (2) 最原始素材 | 浏览器渲染态（IAB 实测）/tokens.json 原始值（发现其自带对比度预算字段）/bridge 编译产物规则/真实键盘交互流 |
| (3) 方法与工具 | web-gui-tester 技能 + Playwright/键盘 API 实测、Python 矩阵计算（rgba 混合色 WCAG 比值）、grep 族扫描、验收脚本化 |
| (4) 第三方证明 | 真实渲染 computed style 断言（见 §三）、252 项矩阵每跑必算（uid-acceptance 验收 17）、19 项验收全绿 |

## 二、矩阵出真金：t14 按钮字色漏网（唯一的真 FAIL）

- 全矩阵 14 主题×双模式×9 信息承载配对=252 项：**唯一 FAIL=t14 玄青按钮白字×青绿底=3.41**（4.5 红线）
- 病根：t14 主色天生偏亮（c500=2.52/c600=3.36，辉光驾驶舱设计）——R21 修数字列文字色时算的是"深字×浅面"方向，按钮"白字×主色底"方向漏算；**验收 8 的 5 对没有 btn-pri-ink×btn-pri-bg，外观数页"24 组对比度已实测达标"文案在修复前是虚假广告**
- 修复：按钮字色 #FFFFFF→**#04201F（pri-900 深墨，5.0:1）**，双处落位（protech-theme.css t14 亮/暗两行 + tokens.json 数据源同步）；其余 24 处白字按钮均为深底达标不受影响
- **真实渲染验证**：外观页切 t14 → computed style `--btn-pri-ink:#04201F` ✓（THEME_MODE 暗色随动同时实证）；测试后已还原用户原主题 t3+light

## 三、浏览器实测（web-gui-tester，IAB）

| 测试点 | 结果 |
|---|---|
| 合同页 DOM 可达性 | PASS——21 个菜单项/表格列头/操作按钮全有可访问名 |
| 表格数字等宽 | PASS——computed `fontVariantNumeric:"tabular-nums"` 真实生效 |
| AI 助手页 V3 结构 | PASS——三通道/三档位 radiogroup 原生 radio 语义+checked 状态、快捷卡、引擎徽标"Hermes · google/gemma-4-e2b" |
| t14 按钮字色 | PASS（见 §二） |
| **键盘焦点环** | **FAIL→已修**——自定义按钮类（pl-collapse-btn/pl-icon-btn）Tab 聚焦后 `matches(':focus-visible')=false` + `outline:none`：.pl-focusable 体系只覆盖挂类元素、bridge 只覆盖 el-* 控件，自定义按钮成孤岛（WCAG 2.4.7）。修复=base.css 全局 `:focus-visible { outline:2px solid var(--focus-ring); outline-offset:1px }` 兜底（规则已实证加载；:focus-visible 键盘启发式在 IAB 合成事件下无法复现=环境伪象，真机 Tab 即证） |
| 图标按钮可访问名 | **FAIL→已修**——AI 页 🎤 语音按钮 accessible name=emoji（读屏无意义）→ `:aria-label="listening ? '停止语音输入' : '开始语音输入'"` |
| 自适应折叠 | PASS（意外实证）——IAB 视口 795px≤1024 触发 R15 自动折叠，菜单折叠态仅显图标 |
| 水印名实背离 | **发现→已修**——注释声称"10s 位移 24px"，实现实为每 10s canvas 重绘（时间戳刷新），无任何位移动画：注释改口径；无运动=reduced-motion 无需豁免 |
| 外观数页文案 | 修复前"24 组对比度已实测达标"为虚假广告（按钮方向漏算）——R29 后文案成真 |

**环境限制如实声明**：IAB 截图 surface 三次 3000ms 超时不可用——全部测试点以 DOM 快照（AI/ARIA 树）+ 只读 computed style 读取作等价证据；:focus-visible 键盘启发式在 CDP 合成事件下不命中（真机行为以浏览器标准为准）。测试全程用户偏好已还原（t3+light）。

## 四、修复清单（7 文件）

| 文件 | 修复 |
|---|---|
| src/theme/protech-theme.css | t14 亮/暗两行 `--btn-pri-ink:#FFFFFF→#04201F` |
| src/theme/tokens.json | t14 light/dark `btn-pri-ink` 数据源同步（其余 24 处白字按钮不动） |
| src/styles/base.css | 全局 `:focus-visible` 兜底（键盘导航一律可见，鼠标不触发） |
| src/views/ai/AiChat.vue | ①阶段轮换豁免（reduce→固定"正在处理…"）②打字机豁免（reduce→直接全文）③🎤 按钮 aria-label |
| src/views/Workbench.vue | wb-shimmer reduced-motion 豁免 |
| src/layout/MainLayout.vue | 水印注释名实对齐（位移→重绘） |
| src/components/pt/PtTable.vue | .cell tabular-nums 组件级兜底（el-table td 全局已有，此条为组件自包含+验收锚点） |

**reduced-motion 覆盖全景（取证后 6 点齐备）**：PtTable 骨架行/PtEmpty 插画/base.css 页面递进/Login 入场（既有）+ Workbench shimmer/AiChat 阶段+打字机（本轮补齐）；水印实测无运动。

## 五、门禁固化（uid-acceptance 15→19 项）

- **验收 16** 动效可达性：reduced-motion 豁免 6 点齐备断言
- **验收 17** 对比度矩阵扩展：**252 项每跑必算**（14×2×9 含按钮字色方向）——验收 8 的 5 对升级版
- **验收 18** 表格数字等宽：PtTable tabular-nums 防回潮
- **验收 19** 键盘焦点环兜底：base.css 全局规则防回潮

## 六、机器证明

| 门禁 | 结果 |
|---|---|
| uid-acceptance（19 项） | **PASS**（16/17/18/19 新增全过） |
| verify-spec / deep-audit（16 断言） | PASS / PASS |
| vite build | ✓ 6.19s，主包 141KB 保持 |

## 七、余项（下批次）

- 出 t14 后 mode 不回退用户原偏好（暗色随动单向）——需产品决策（随动语义 vs 记忆语义），本轮仅记录
- 真机键盘走查（Tab 全站巡检）——自动化无法复现 :focus-visible 启发式，需人工一轮
- Playwright 截图回归基线（截图面 IAB 不可用，CLI headless 模式待启）
