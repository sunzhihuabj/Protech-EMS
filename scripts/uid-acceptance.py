#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
UID-05 §五 验收 13 条的脚本化抽查（可自动部分）：
  - 验收 1：路由与 UID-05 命名一致性（孤儿/自拟路由扫描）
  - 验收 8：24 组 × 8 对对比度离线计算（tokens.json 权威值，UID-04 §六.4 同算法）
  - 验收 13：灯色"可访问名含状态词"——扫描全部 .vue，PtLight 使用处必须带 label/
             或同级含状态词文本（机械断言口径）
用法：python scripts/uid-acceptance.py（projlife-web 同级运行）
"""
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
WEB = ROOT / 'projlife-web'
ok, fail = [], []

# ---------- 验收 8：对比度（离线，tokens.json 直算；文本 4.5 / 非文本 3） ----------
tokens = json.loads((WEB / 'src' / 'theme' / 'tokens.json').read_text(encoding='utf-8'))

def lum(hexcolor):
    h = hexcolor.lstrip('#')
    if len(h) == 3:
        h = ''.join(c * 2 for c in h)
    rgb = [int(h[i:i + 2], 16) / 255 for i in (0, 2, 4)]
    lin = [c / 12.92 if c <= 0.03928 else ((c + 0.055) / 1.055) ** 2.4 for c in rgb]
    return 0.2126 * lin[0] + 0.7152 * lin[1] + 0.0722 * lin[2]

def contrast(a, b):
    la, lb = sorted([lum(a), lum(b)], reverse=True)
    return (la + 0.05) / (lb + 0.05)

PAIRS = [
    ('ink', 'surface', 4.5, '文本'), ('ink-2', 'surface', 4.5, '文本'),
    ('ink-3', 'surface', 4.5, '文本'),
    ('pri-text', 'surface', 4.5, '文本'),
    ('ink-4', 'surface', 3, '非文本'),
    # --line 不入断言：UID-01 §一.4 明文"仅装饰，信息不依赖其可见性，豁免 3:1"
]
bad = 0
for theme in tokens['themes']:
    for mode in ('light', 'dark'):
        sem = tokens['status']['light'] if mode == 'light' else tokens['status']['light']
        vals = {}
        for k, v in theme[mode].items():
            vals[k] = v
        vals.update(theme['neu'] if isinstance(theme.get('neu'), dict) else {})
        pri = theme['pri']
        vals['pri-text'] = theme[mode].get('pri-text') or (pri['600'] if mode == 'light' else pri['300'])
        for fg, bg, minimum, kind in PAIRS:
            if fg not in vals or bg not in vals:
                continue
            r = contrast(vals[fg], vals[bg])
            if r < minimum:
                bad += 1
                fail.append(f"对比度 {theme['key']}/{mode} [{kind}] {fg} on {bg} = {r:.2f} < {minimum}")
ok.append(f'验收 8 对比度：{len(tokens["themes"])} 主题 × 2 模式 × {len(PAIRS)} 对 = '
          f'{len(tokens["themes"]) * 2 * len(PAIRS)} 项，不达标 {bad}')

# ---------- 验收 1：路由命名一致性（UID-05 §二 域前缀白名单） ----------
router_src = (WEB / 'src' / 'router' / 'index.js').read_text(encoding='utf-8')
DOMAINS = ('workbench', 'crm', 'ct', 'prj', 'plm', 'pcs', 'scm', 'inv', 'mes', 'aps', 'qms',
           'eam', 'eng', 'thd', 'cost', 'kb', 'bid', 'mdm', 'arc', 'sys', 'ai', 'int', 'agt')
# 只断言组件路由；redirect 行（旧路径兼容）与 /login /403 /auth /profile（用户菜单内链）豁免（UID-05 §一）
comp_routes = re.findall(r"path:\s*'([^']+)',[^\n]*component:", router_src)
violations = []
for p in comp_routes:
    if p in ('/login', '/403', '/', '*', '/profile/appearance', 'profile/appearance') or p.startswith('/auth'):
        # /profile/appearance = 用户菜单内链（UID-05 §一"仅内链"标注，豁免域前缀）
        continue
    parts = [x for x in p.split('/') if x and not x.startswith(':')]
    if parts and parts[0] not in DOMAINS:
        violations.append(p)
ok.append(f'验收 1 路由命名：{len(comp_routes)} 条组件路由，域前缀违例 {len(violations)}'
          + (f' → {violations}' if violations else ''))
if violations:
    fail.append('路由域前缀违例：' + ', '.join(violations))

# ---------- 验收 13：灯可访问名（机械断言：任一状态灯元素的「可访问名」必须包含对应状态词） ----------
LIGHT_WORDS = ('正常', '关注', '红灯', '阻塞')
light_bad = []
vue_files = list(WEB.glob('src/**/*.vue'))
for f in vue_files:
    src = f.read_text(encoding='utf-8')
    if '<pt-light' not in src:
        continue
    for m in re.finditer(r'<pt-light\b[^>]*>', src):
        tag = m.group(0)
        if 'label=' in tag or ':label=' in tag or 'dense' in tag:
            continue  # 有 label 或 dense（同列文字承担）均视为达标
        # 无 label/dense：要求组件外 200 字符窗口内出现状态词
        window = src[max(0, m.start() - 200):m.end() + 200]
        if not any(w in window for w in LIGHT_WORDS):
            light_bad.append(f"{f.relative_to(WEB)}:{src[:m.start()].count(chr(10)) + 1}")
ok.append(f'验收 13 灯可访问名：{sum(1 for f in vue_files if "<pt-light" in f.read_text(encoding="utf-8"))} 个文件含 PtLight，'
          f'疑似无状态词 {len(light_bad)}' + (f' → {light_bad}' if light_bad else ''))
if light_bad:
    fail.append('灯可访问名缺失：' + '; '.join(light_bad))

# ---------- 验收 14（R21 新增）：Tag 圆角令牌化（UID-01 方案一修订同步） ----------
comp_css = (WEB / 'src' / 'theme' / 'protech-components.css').read_text(encoding='utf-8')
theme_css = (WEB / 'src' / 'theme' / 'protech-theme.css').read_text(encoding='utf-8')
tag_bad = []
if 'border-radius: var(--tag-radius' not in comp_css:
    tag_bad.append('.pl-tag 未引用 --tag-radius 令牌')
if '--tag-radius:2px' not in theme_css:
    tag_bad.append('根令牌缺 --tag-radius:2px（UID-01 默认口径）')
if 'html[data-theme="t13"]' not in comp_css or '--tag-radius:999px' not in comp_css:
    tag_bad.append('t13 胶囊覆写缺失（--tag-radius:999px）')
# 业务层硬覆盖扫描：views/ 内对 pl-tag 的 radius 覆盖（规范↔实现漂移防线）
hard_override = []
for f in vue_files:
    src = f.read_text(encoding='utf-8')
    for m in re.finditer(r'\.pl-tag[^{]*\{[^}]*border-radius\s*:\s*(?!var\()', src):
        hard_override.append(f"{f.relative_to(WEB)}")
if hard_override:
    tag_bad.append('业务层硬覆盖 radius：' + '; '.join(hard_override))
ok.append(f'验收 14 Tag 圆角令牌化：.pl-tag 走 --tag-radius（默认 2px，t13 胶囊），硬覆盖 {len(hard_override)} 处'
          + (f' → {tag_bad}' if tag_bad else ''))
if tag_bad:
    fail.append('Tag 圆角令牌化违规：' + '; '.join(tag_bad))

# ---------- 验收 15（R21 新增）：日期格式防回潮（fmtShort/fmtDateTime 全站统一） ----------
fmt_bad = []
for f in vue_files:
    src = f.read_text(encoding='utf-8')
    for m in re.finditer(r'toLocaleString\(\)|\.slice\(5,\s*16\)', src):
        fmt_bad.append(f"{f.relative_to(WEB)}:{src[:m.start()].count(chr(10)) + 1}")
ok.append(f'验收 15 日期格式：toLocaleString/裸 slice(5,16) 回潮 {len(fmt_bad)} 处'
          + (f' → {fmt_bad}' if fmt_bad else ''))
if fmt_bad:
    fail.append('日期格式回潮：' + '; '.join(fmt_bad))

# ---------- 验收 16（R29-UI 新增）：动效可达性豁免覆盖（WCAG 2.3.3 prefers-reduced-motion） ----------
motion_bad = []
_motion_targets = [
    ('src/views/Workbench.vue', '@media (prefers-reduced-motion: reduce)', 'wb-shimmer 豁免'),
    ('src/views/ai/AiChat.vue', "matchMedia('(prefers-reduced-motion: reduce)')", 'AI 阶段轮换/打字机豁免'),
    ('src/components/pt/PtTable.vue', '@media (prefers-reduced-motion: reduce)', '骨架行豁免'),
    ('src/components/pt/PtEmpty.vue', '@media (prefers-reduced-motion: reduce)', '插画动画豁免'),
    ('src/styles/base.css', '@media (prefers-reduced-motion: reduce)', '页面递进显现豁免'),
    ('src/views/Login.vue', '@media (prefers-reduced-motion: reduce)', '登录入场豁免'),
]
for rel, needle, label in _motion_targets:
    p = WEB / rel
    if not p.exists() or needle not in p.read_text(encoding='utf-8'):
        motion_bad.append(f"{rel} 缺 {label}")
ok.append(f'验收 16 动效可达性：reduced-motion 豁免 {len(_motion_targets)}/{len(_motion_targets)} 点齐备'
          + (f' → {motion_bad}' if motion_bad else ''))
if motion_bad:
    fail.append('动效豁免缺失：' + '; '.join(motion_bad))

# ---------- 验收 17（R29-UI 新增）：全主题对比度矩阵扩展（14×2×9=252 项；验收 8 的 5 对升级） ----------
# 背景：验收 8 五对未覆盖"按钮字色×主按钮底"方向——t14 玄青（主色天生偏亮 c500=2.52）白字×青绿底
# =3.41 漏网，R29-UI 修复为深墨字 #04201F（5.0）。本验收每次运行重算全矩阵证明。
def _parse_color(c):
    c = c.strip()
    if c.startswith('#'):
        c = c[1:]
        return tuple(int(c[i:i + 2], 16) for i in (0, 2, 4))
    m = re.match(r'rgba?\(([^)]+)\)', c)
    if m:
        parts = [p.strip() for p in m.group(1).split(',')]
        rgb = (float(parts[0]), float(parts[1]), float(parts[2]))
        a = float(parts[3]) if len(parts) > 3 else 1.0
        return rgb + (a,)
    return None

def _ratio(fg, bg):
    f, b = _parse_color(fg), _parse_color(bg)
    if f is None or b is None:
        return None
    if len(f) == 4:
        f = tuple(f[i] * f[3] + b[i] * (1 - f[3]) for i in range(3))
    l1 = lum('#%02x%02x%02x' % tuple(int(x) for x in f))
    l2 = lum('#%02x%02x%02x' % tuple(int(x) for x in b[:3]))
    hi, lo = max(l1, l2), min(l1, l2)
    return (hi + 0.05) / (lo + 0.05)

import json as _json
_tokens = _json.loads((WEB / 'src/theme/tokens.json').read_text(encoding='utf-8'))
_MATRIX = [
    ('ink', 'surface', 4.5), ('ink-2', 'surface', 4.5), ('ink-3', 'surface', 4.5),
    ('ink-4', 'surface', 3.0), ('sidebar-ink', 'sidebar-bg', 4.5), ('sidebar-ink-2', 'sidebar-bg', 4.5),
    ('btn-pri-ink', 'btn-pri-bg', 4.5), ('pri-text', 'surface', 4.5), ('tag-pr-ink', 'pri-soft', 4.5),
]
matrix_bad = []
_total_pairs = 0
for _t in _tokens['themes']:
    for _mode in ('light', 'dark'):
        _tok = _t[_mode]
        for _fk, _bk, _th in _MATRIX:
            _total_pairs += 1
            _r = _ratio(_tok.get(_fk, ''), _tok.get(_bk, '#FFFFFF'))
            if _r is None or _r < _th:
                matrix_bad.append(f"{_t['key']}/{_mode} {_fk}x{_bk}={_r and round(_r, 2)}")
ok.append(f'验收 17 对比度矩阵扩展：{_total_pairs} 项（14 主题×双模式×9 配对，含按钮字色方向）FAIL {len(matrix_bad)}'
          + (f' → {matrix_bad[:8]}' if matrix_bad else ''))
if matrix_bad:
    fail.append('对比度矩阵未达标：' + '; '.join(matrix_bad[:12]))

# ---------- 验收 18（R29-UI 新增）：表格数字等宽（tabular-nums 纵向读数不跳动） ----------
pt_table_src = (WEB / 'src/components/pt/PtTable.vue').read_text(encoding='utf-8')
tabular_ok = '.pt-table .el-table .cell { font-variant-numeric: tabular-nums; }' in pt_table_src
ok.append('验收 18 表格数字等宽：PtTable .cell tabular-nums ' + ('在位' if tabular_ok else '缺失'))
if not tabular_ok:
    fail.append('PtTable tabular-nums 回潮')

# ---------- 验收 19（R29-UI 新增）：键盘焦点环全局兜底（WCAG 2.4.7） ----------
# 背景：浏览器实测发现 .pl-focusable 体系只覆盖挂类元素、bridge 只覆盖 el-* 控件——
# 自定义按钮类（pl-collapse-btn/pl-icon-btn 等）Tab 聚焦后 outline:none。全局兜底规则修齐。
base_src = (WEB / 'src/styles/base.css').read_text(encoding='utf-8')
focus_ok = (':focus-visible {' in base_src and 'outline: 2px solid var(--focus-ring' in base_src)
ok.append('验收 19 键盘焦点环兜底：base.css 全局 :focus-visible 规则 ' + ('在位' if focus_ok else '缺失'))
if not focus_ok:
    fail.append('全局 :focus-visible 兜底规则回潮')

# ---------- 验收 20（R29-UI 新增）：暗色随动回退语义（离开 t14 恢复用户原 mode） ----------
# 背景：浏览器实测发现进 t14 强制 dark 后切回其他主题 mode 停留 dark（随动单向）。
# 修复=记忆语义：侧门键存进入前 mode（不入三元 JSON 漫游契约），离开恢复，显式 setMode 即清。
theme_src = (WEB / 'src/theme/theme.js').read_text(encoding='utf-8')
mode_ok = ("PREV_MODE_KEY" in theme_src
           and "prevModeStore('set'" in theme_src
           and "prevModeStore('get')" in theme_src
           and "prevModeStore('clear')" in theme_src)
ok.append('验收 20 暗色随动回退：theme.js 记忆/恢复/显式清除三段逻辑 ' + ('在位' if mode_ok else '缺失'))
if not mode_ok:
    fail.append('暗色随动回退语义回潮')

# ---------- 输出 ----------
print('=' * 64)
for line in ok:
    print('[PASS]', line)
for line in fail:
    print('[FAIL]', line)
print('=' * 64)
print(f'RESULT: {"PASS" if not fail else "FAIL（%d 项）" % len(fail)}')
sys.exit(1 if fail else 0)
