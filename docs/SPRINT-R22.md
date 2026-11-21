# SPRINT-R22 · 表单迁移 + 批量操作（codebuddy 意见书 P1-3.4/P1-3.2）

> 日期：2026-11-21 ｜ 前置：R21（P0 全清 + 验收 14/15 脚本化）

---

## 一、P1-3.4 表单校验模式升级（两个入口）✅
1. **Projects 手动立项**：el-form 接 :model/:rules/ref="projForm"，五字段 prop 落位（mdProjectId/projectName/managerId/planStart 必填 + 名称长度 2-60）；save() → validate()，planEnd 配对校验保留（结束必填且 ≥ 开始）；错误落位+自动聚焦，替换原整页 toast
2. **MdmConsole 两个建档弹窗**：新建客户（customerName/level/customerType rules）+ 新建物料（materialName/category/unit rules）→ validate 包装；校验失败字段级红字+聚焦，替换原 `$message.warning` 整页 toast
3. 历史查询类表单（筛选区）按意见书口径不迁移

## 二、P1-3.2 批量操作（两个场景）✅
1. **合同批量提交评审**：Contracts pt-table 开 selectable + selection-change（PtTable 已内置转发）→ 批量条（已选 N/超 50 提示/按钮 v 随选中显隐）→ `batchSubmitReview`：仅 DRAFT 可提交（非草稿跳过并计数）、>50 引导导出、$confirm 后复用单条接口 `POST /contract/{id}/review/submit` 循环、成功/失败汇总+失败明细弹窗
2. **检验单批量录入结论**：Inspection pt-table 开 selectable → 批量条"批量录入结论"（qms:inspect 门禁）→ 弹窗选结论（PASS/FAIL）+备注留痕 → 循环 `POST /qms/inspections/{id}/correct`（PROCESS 来源联动 MES 放行语义不变）+ 汇总
3. 均复用单条接口循环，无后端新增；>50 上限提示（意见书口径）

## 三、回归
- vite build ✓ ×N；全反应堆 mvn test 120/120；verify-spec PASS；uid-acceptance PASS（含新增 14/15）
- 已知边界：批量接口无事务包裹（复用单条接口循环的既定口径，部分成功部分失败有明细可查）

## 四、余项（R23）
- P1-3.3 上帝页面拆分（EngPortal 41.7KB/MdmConsole 35.4KB/Inventory 32.9KB → tab 子组件化）
- P2：Element 按需引入、PtFilterBar min-width 化、弹窗内列表 PtEmpty、Workbench 骨架、t13 对比度 high 走查
