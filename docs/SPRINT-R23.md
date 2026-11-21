# SPRINT-R23 · 上帝页拆分 + P2 快速项（codebuddy 意见书 P1-3.3 / P2-2）

> 日期：2026-11-21 ｜ 前置：R21（P0 全清）/ R22（表单+批量）

---

## 一、P1-3.3 上帝页面拆分 ✅（12 个异步子组件，主文件 113KB → 4.96KB）

| 上帝页 | 原大小 | 主文件现大小 | 拆出子组件（异步 chunk） |
|---|---|---|---|
| EngPortal.vue | 42.7KB（chunk 37.65KB） | **1.71KB** | portal/DispatchTab 7.02KB + RecordsTab 10.42KB + AfterTab 4.34KB + CrewTab 5.31KB + UnitsTab 11.62KB |
| MdmConsole.vue | 36.4KB | **1.77KB** | console/CustomersTab 11.08KB + ProjectsTab 20.08KB + MaterialsTab 5.73KB |
| Inventory.vue | 33.6KB（chunk 32.9KB） | **1.48KB** | inventory/TxnTab 7.39KB + CountTab 10.37KB + SlowTab 8.59KB + ReplenishTab 7.66KB |

**拆分纪律**：
- 业务逻辑逐行原样迁移（零改动，仅归位）；每个子组件自包含（自行加载数据/持有弹窗），消除跨 tab 状态耦合
- 父框架 = el-tabs 骨架 + `components: { X: () => import(...) }` 异步注册 + `keep-alive` + `v-if` 按 tab 挂载 → 首访才加载对应 chunk（首屏性能目标达成），切换回缓不重载
- 跨 tab 数据通知走事件（customers-changed/txn-changed），子组件 activated 自刷新
- 不拆路由（17 条旧路径重定向契约不变）

## 二、P2-2 PtFilterBar 宽度弹性化 ✅
- 三处固定 `width: 160/150/200px` → `min-width + flex: 0 1 auto`（窄屏收缩、宽屏弹性）；页面级内联宽度随拆分顺带清理，不单独立项

## 三、回归
- vite build ✓（12 个新 chunk 全部产出）；全反应堆 mvn test 120/120；verify-spec PASS；uid-acceptance PASS（15 项）

## 四、余项（R24 或后续）
- P2-1 Element 按需引入（Vite 5 路线下建议 unplugin-vue-components + ElementUiResolver 方案重评估——babel-plugin-component 为 webpack 时代方案，直接套用风险高，单列技术债）
- P2-3 弹窗内列表 PtEmpty（ECO 列表/通知区）
- P2-4 t13 对比度 high 模式走查
- L2-6 余点 AGT-04/05 增强/17/20
