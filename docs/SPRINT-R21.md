# SPRINT-R21 · UI 重构验收整改（codebuddy 意见书 P0 全清 + P1-3.1）

> 日期：2026-11-21 ｜ 前置：UI 重构报告评审（t1/t13/t14 三方向落地后的验收意见书）
> 范围：意见书 §二 P0×3 + §三 P1-3.1 + 验收脚本化（§五 第 5/3 项工具化）

---

## 一、P0 整改明细

### P0-2.1 Tag 圆角令牌化（方案一：UID-01 修订）✅
- **UID-01 §规格表（line 140）已修订**：「高 22 / `--r-1` / 12px 永不变化」→「高 22 / `--tag-radius` / 12px 永不变化（R21 修订：圆角开放为令牌，默认 `--r-1`=2px，t13 覆写 `--r-pill`=999px 胶囊；高度与字号仍是硬红线）」
- **代码**：protech-theme.css 根令牌 `--tag-radius:2px`；protech-components.css `.pl-tag` → `border-radius: var(--tag-radius, var(--r-1))`；t13 覆写块 `html[data-theme="t13"]{--tag-radius:999px}`
- **验收同步**：uid-acceptance.py 新增**验收 14**——.pl-tag 必须引用令牌/根令牌默认 2px/t13 胶囊覆写在位/**业务层硬覆盖扫描 0 处**
- 方案二（放弃胶囊）未采用；业务层绕令牌硬覆盖 = 违规（验收 14 机械拦截）

### P0-2.2 t14 亮态差异化 + 暗色随动 ✅
- tokens.json t14.note 追加「本主题建议搭配暗色模式使用（切换时自动随动 dark）」
- theme.js：`THEME_MODE = { t14: 'dark' }`——applyTheme 后随动 setMode（与密度随动同构）
- **t14 亮态差异化**（protech-components.css）：`.pt-metric-value` 大数 / `.el-table .cell` 数字列 / `.pl-tag-flow` 青绿着色
- **可访问性偏离记录**：意见书建议大数用 `--pri-300`——浅青灰面上 5AD2BF 对比度仅约 1.9:1（<4.5 文本红线），改用 `--pri-600`（约 4.8:1 达标），青绿着色辨识目标一致。此偏离已记录，验收 8 对比度 140 项全过
- 遗留：意见书原文若坚持 pri-300 需设计侧重新给色（当前以可访问性优先）

### P0-2.3 偏好多端一致性 ✅
- **V33__user_pref_json.sql**：sys_user.theme_code VARCHAR(24)→120（已直导共享库；兼容字段方案：历史纯键向后兼容，`{` 开头=JSON 三元）
- **ThemeReq**：@Pattern(t1-t12) → @Size(120)（双格式无法用单正则表达，白名单校验移 AuthService）
- **AuthService.saveTheme**：白名单校验（PLAIN_THEME 纯键 / PREF_JSON `{"theme","mode","density"}` 三元，非法 400）
- **store.saveTheme**：接受 `{themeCode, mode, density}` 对象 → JSON 序列化入 theme_code
- **fetchMe 恢复**：`{` 开头解析 JSON → applyTheme + applyMode + applyDensity 逐项恢复（保存值优先于主题随动建议）；纯键走原路径
- **Appearance 页**：choose/setMode/setDensity 全部带三元持久化（setMode/setDensity 此前仅本地生效不落服务端——P0-2.3 的实际病灶）；lastThemeKey 跟踪修复 JSON 存量下的主题键回查

## 二、P1-3.1 formatter 扫尾 ✅
- Workbench.shortTime / Aps.plannedStart / PtSpcChart.xLabels 三处 `.slice(5,16)` → fmtShort 统一
- **验收 15**（新增）：views/ + components/ `toLocaleString()` 与裸 `.slice(5,16)` 回潮机械断言——首轮即抓出上述 3 处，修复后 0 处

## 三、验收脚本化 ✅
- **验收 14**（Tag 圆角令牌化）与**验收 15**（日期格式防回潮）并入 uid-acceptance.py
- 验收 8 计数文案修正（12→14 主题动态；t13/t14 对比度 140 项自动纳入验证）
- 全量结果：PASS（14 主题 × 2 模式 × 5 对 = 140 对比度 + 路由 52 + 灯 2 文件 + Tag 令牌化 + 格式 0 回潮）

## 四、修复合并说明
- 本轮含**前置未提交工作**的收口：t13/t14 主题令牌（tokens.json +232 行）、密度随动、formatter 部分推广、PtTable 骨架等 17 文件——意见书评审即针对该工作树状态
- AuthService 结构修复：python 批量替换曾把静态字段插到 @Transactional 与方法签名之间（编译失败 非法逃逸+结构错位），Edit 工具重构修复
- .m2 陈旧 jar 致 S29/S31/S9S10 三测失败（ClassNotFoundException DataScopeGuard 等）——全仓 `mvn install -DskipTests` 同步后 120/120 全绿，非代码问题

## 五、意见书后续批次状态
- P1-3.2 批量操作两场景 / P1-3.3 上帝页面拆分 / P2 全部 → R22/R23 批次（未开工）
- 验收 1~15 脚本化已覆盖意见书 §五 验收标准第 2/3/5 项；第 1/4/6 项（组合切换/引擎健壮性/双端一致）= 运行态人工+回归用例
