# -*- coding: utf-8 -*-
"""protech-theme.css ← tokens.json 同步器。

protech-theme.css 头部自述"自动生成，勿手改"，但原生成器 visual/_tokens.py 不在本仓库
（随 projlife-dev 线遗留）——14 套主题在本仓实际靠手工同步三处副本（tokens.json / 本 CSS /
引擎 TABLE）。品牌主题接入（t15+）后手工同步不再可靠，故复原生成器。

    python scripts/theme_css_sync.py --check   门禁：生成结果与仓库文件逐字节比对，漂移即非零退出
    python scripts/theme_css_sync.py --write   把 tokens.json 的变更写回 CSS

范围 = 文件内全部「数据段」（以 `/* ===== N.` 段落注释为锚点定位）：
  1  :root 固定语义色行          1b 兜底块（t1 亮/暗）
  2  亮态主题令牌                 3  暗态主题令牌
  4  暗态语义色（逐主题暗面）     5b 品牌主题形态覆写（tokens.json 的 shape 字段，可无）
  7  打印强制亮色的令牌主体
锚点之间的其余内容（字体栈、间距/圆角基准、过渡、注释）原样保留，不由本脚本产出。
tokens.json 是唯一色值来源；CSS 里出现而 tokens.json 没有的色值即视为漂移。
"""
import argparse
import difflib
import io
import json
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TOKENS = os.path.join(ROOT, 'projlife-web', 'src', 'theme', 'tokens.json')
CSS = os.path.join(ROOT, 'projlife-web', 'src', 'theme', 'protech-theme.css')
MARK = '/* ===== '
FALLBACK_KEY = 't1'   # 1b 兜底块与 7 打印块写死的基准主题（注释口径"按 t1 亮色渲染"）
# shape 字段允许的键：圆角类输出为 px，字体类原样输出（令牌值本身带引号/回退栈）
SHAPE_PX = ('r-1', 'r-2', 'r-3', 'r-4', 'tag-radius', 'btn-radius', 'r-pill')
SHAPE_FONT = ('sans', 'mono')


def _read(path):
    raw = io.open(path, 'rb').read()
    return raw.decode('utf-8').replace('\r\n', '\n'), (b'\r\n' in raw)


def load_tokens(path=TOKENS):
    with io.open(path, encoding='utf-8') as f:
        return json.load(f)


def dump_tokens(d):
    """与仓库 tokens.json 逐字节同构的序列化：1 空格缩进 / LF / 无末尾换行 /
    themes 数组闭合括号顶格（最后一点与 json.dumps(indent=1) 默认输出不同，故做一次替换）。
    改 tokens.json 一律经 load_tokens → dump_tokens，避免回写扰动格式。"""
    return json.dumps(d, ensure_ascii=False, indent=1).replace('\n ]\n}', '\n]\n}')


def _kv(d, prefix=''):
    return ''.join('--%s%s:%s;' % (prefix, k, v) for k, v in d.items())


def _theme_body(t, mode_tokens, mode='light'):
    """规则主体：主色阶 + 中性阶 + accent + 角色令牌（键序即 tokens.json 键序）。
    accent 为 null 时取主色阶 300 档——原生成器的隐含规则（t13/t14 的 accent 为 null，
    CSS 里实际是各自的 pri-300；t7 石墨金的 accent=#B08A3E 则原样输出）。
    暗态可用 dark-pri 覆写主色阶（R42）：中性主色的品牌（如 Vercel 墨黑）在深面上图标/激活态
    会隐形，暗态换品牌自己的强调色阶；未声明的主题两模式共用 pri，既有 14 套不受影响。"""
    pri = t.get('dark-pri') if (mode == 'dark' and t.get('dark-pri')) else t['pri']
    accent = t['accent'] if t['accent'] is not None else pri['300']
    return _kv(pri, 'pri-') + _kv(t['neu'], 'n-') + '--accent:%s;' % accent + _kv(mode_tokens)


def _rule(t, mode):
    return 'html[data-theme="%s"][data-mode="%s"]{color-scheme:%s;%s}' % (
        t['key'], mode, mode, _theme_body(t, t[mode], mode))


def _dark_status_rule(t, status):
    ink, bg = status['darkInk'], status['darkBgByTheme'][t['key']]
    s = _kv({k: ink[k] for k in ('up', 'down', 'flat', 'danger', 'warn', 'ok')})
    for k in ('danger', 'warn', 'ok', 'up', 'down'):
        s += '--%s-bg:%s;--%s-ink:%s;' % (k, bg[k + '-bg'], k, ink[k])
    return 'html[data-theme="%s"][data-mode="dark"]{%s}' % (t['key'], s)


def _shape_rule(t):
    sh = t['shape']
    px = ''.join('--%s:%spx;' % (k, sh[k]) for k in SHAPE_PX if k in sh)
    font = ''.join('--%s:%s;' % (k, sh[k]) for k in SHAPE_FONT if k in sh)
    return 'html[data-theme="%s"]{%s%s}' % (t['key'], px, font)


def _anchor(lines, prefix):
    for i, line in enumerate(lines):
        if line.startswith(MARK + prefix):
            return i
    raise SystemExit('protech-theme.css 锚点缺失："%s"' % prefix)


def generate(tokens, current):
    """返回 (新文本, 统计)。current 为当前 CSS 文本（已归一为 \\n）。"""
    themes = tokens['themes']
    by_key = {t['key']: t for t in themes}
    base = by_key[FALLBACK_KEY]
    # shape 只认已知键：写错键名会被静默丢弃，这里直接报错
    for t in themes:
        stray = [k for k in (t.get('shape') or {}) if k not in SHAPE_PX + SHAPE_FONT]
        if stray:
            raise SystemExit('tokens.json %s.shape 含未知键 %s（可用：%s）' % (t['key'], stray, SHAPE_PX + SHAPE_FONT))
    lines = current.split('\n')

    # 1. :root 固定语义色行（两格缩进、以 --up: 起头的那一行）
    for i, line in enumerate(lines):
        if line.startswith('  --up:'):
            lines[i] = '  ' + _kv(tokens['status']['light'])
            break
    else:
        raise SystemExit('protech-theme.css 未找到 :root 语义色行')

    def replace_region(start_prefix, end_prefix, body_lines):
        a = _anchor(lines, start_prefix) + 1
        b = _anchor(lines, end_prefix)
        lines[a:b] = body_lines

    # 1b 兜底块
    fb = ['html{color-scheme:light;%s}' % _theme_body(base, base['light'], 'light'),
          '@media (prefers-color-scheme:dark){html:not([data-mode]){color-scheme:dark;%s}}'
          % _theme_body(base, base['dark'], 'dark')] + ['']   # 段末空行与下一段注释隔开
    replace_region('1b.', '2.', fb)

    # 2 亮态（主题可带 cssComment：规则前输出一行注释）
    out = []
    for t in themes:
        if t.get('cssComment'):
            out.append('/* %s */' % t['cssComment'])
        out.append(_rule(t, 'light'))
    replace_region('2.', '3.', out + [''])

    # 3 暗态
    replace_region('3.', '4.', [_rule(t, 'dark') for t in themes] + [''])

    # 4 暗态语义色
    replace_region('4.', '5.', [_dark_status_rule(t, tokens['status']) for t in themes] + [''])

    # 5b 品牌形态覆写：落在 5 与 6 之间；已存在则整段重生成（先清再插）
    # 先定位再切片：start 指向已有的 5b 段首（无则与 s6 重合 = 纯插入）
    s6 = _anchor(lines, '6.')
    s5b = next((i for i, line in enumerate(lines) if line.startswith(MARK + '5b.')), None)
    shaped = [t for t in themes if t.get('shape')]
    block = []
    if shaped:
        block.append(MARK + '5b. 品牌主题形态覆写（圆角/字体随品牌；数据源 tokens.json 的 shape 字段） ===== */')
        block += [_shape_rule(t) for t in shaped]
    lines[s5b if s5b is not None else s6:s6] = block

    # 7 打印块主体
    head = '  html,html[data-theme][data-mode]{color-scheme:light;'
    for i, line in enumerate(lines):
        if line.startswith(head):
            lines[i] = head + _theme_body(base, base['light'], 'light') + '}'
            break
    else:
        raise SystemExit('protech-theme.css 未找到打印块规则')

    return '\n'.join(lines), {'themes': len(themes), 'shaped': len(shaped)}


def run(write=False, tokens_path=TOKENS, css_path=CSS):
    """返回 (ok, 详情文本)。ok=False 且 write=True 时写回并返回 True。"""
    tokens = load_tokens(tokens_path)
    cur, crlf = _read(css_path)
    new, stat = generate(tokens, cur)
    if new == cur:
        return True, 'CSS 令牌段与 tokens.json 一致（%d 套主题，%d 套带形态覆写）' % (stat['themes'], stat['shaped'])
    if write:
        with io.open(css_path, 'wb') as f:
            f.write((new.replace('\n', '\r\n') if crlf else new).encode('utf-8'))
        return True, '已写回 protech-theme.css（%d 套主题，%d 套带形态覆写）' % (stat['themes'], stat['shaped'])
    diff = list(difflib.unified_diff(cur.split('\n'), new.split('\n'), 'protech-theme.css(仓库)', 'tokens.json(生成)', lineterm='', n=0))
    return False, 'CSS 令牌段与 tokens.json 漂移，差异 %d 行（先跑 python scripts/theme_css_sync.py --write）\n%s' % (
        max(len(diff) - 2, 0), '\n'.join(x[:200] for x in diff[:24]))


if __name__ == '__main__':
    ap = argparse.ArgumentParser(description='protech-theme.css ← tokens.json 同步器')
    ap.add_argument('--check', action='store_true', help='只校验不写回（漂移即退出码 1）')
    ap.add_argument('--write', action='store_true', help='把 tokens.json 的变更写回 CSS')
    a = ap.parse_args()
    ok, msg = run(write=a.write)
    print(msg)
    sys.exit(0 if ok else 1)
