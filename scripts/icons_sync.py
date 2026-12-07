# -*- coding: utf-8 -*-
"""Protech 图标数据生成器：src/theme/icons/lucide.nodes.json → 两个生成物。

    python scripts/icons_sync.py --check   # 只校验：生成结果与仓库里的文件逐字节一致，否则 exit 1
    python scripts/icons_sync.py --write   # 写回

生成物（都是生成结果，请勿手改）：
  1. projlife-web/src/components/pt/icons.js          PtIcon 用的字形数据 + Element 对照表 EL_ICON
  2. projlife-web/src/styles/protech-icons.css         Element 图标字体桥接：el-icon-* → Lucide 线框

纪律同 theme_css_sync.py：改图标 = 改源数据（lucide.nodes.json / 本文件的 EL_ICON）后重跑 --write。
字形来源与许可见 icons.js 头部；这里不产生任何字形，只做排版与守卫：
  · 名称必须是 kebab-case，且在 EL_ICON（Element 图标类名对照表）里出现的名称必须存在；
  · 节点只允许 SVG 基本图形标签（防把 <script>/<foreignObject> 之类带进渲染函数）；
  · 属性值不得含 "<"（PtIcon 以属性方式渲染，不做字符串拼接，这里是二道保险）。

图标桥接的做法：Element 的每个图标是一条 `.el-icon-xxx:before{content:"\\e6xx"}`。桥接样式用同一选择器
把 content 置空，并把这个伪元素画成「字形 SVG 当遮罩、底色取 currentColor」的方块——于是存量模板里的
<i class="el-icon-plus"> / icon="el-icon-plus" 以及 Element 组件内部的箭头/关闭/对勾，不改一行模板就
统一成线框语言；动态拼接的类名同样命中，颜色仍跟随元素自身的 color。不支持 mask 的浏览器不命中
@supports，保留原字体图标。
"""
import io
import json
import os
import re
import sys
from urllib.parse import quote

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, 'projlife-web', 'src', 'theme', 'icons', 'lucide.nodes.json')
DST_JS = os.path.join(ROOT, 'projlife-web', 'src', 'components', 'pt', 'icons.js')
DST_CSS = os.path.join(ROOT, 'projlife-web', 'src', 'styles', 'protech-icons.css')
TAGS = {'path', 'circle', 'rect', 'line', 'polyline', 'polygon', 'ellipse', 'g'}

# Element UI 2.15 图标字体类名（去掉 el-icon- 前缀）→ 本图标集名称。同一 Element 名只允许一个目标；
# 这里的每个键都会生成一条图标桥接规则（protech-icons.css）。
# 取的是「语义最近」的线框字形，不是形似：Element 的实心图标没有一一对应的线框版。
# 注意 el-icon-upload-success / el-icon-close-tip 是 Element 的状态修饰类、不是字形类，不得收进本表。
EL_ICON = {
    'plus': 'plus', 'search': 'search', 'refresh': 'refresh-cw', 'refresh-right': 'rotate-cw', 'cpu': 'cpu',
    'magic-stick': 'wand-sparkles', 's-check': 'badge-check', 'delete': 'trash-2', 'circle-check': 'circle-check',
    'circle-close': 'circle-x', 'warning-outline': 'triangle-alert', 'warning': 'triangle-alert',
    'user': 'users', 'upload': 'upload', 'upload2': 'upload', 's-order': 'file-signature',
    's-data': 'chart-column', 'office-building': 'building-2', 'lock': 'lock', 'key': 'key-round',
    'finished': 'clipboard-check', 'download': 'download', 'connection': 'network', 'box': 'box', 'bell': 'bell',
    'video-play': 'play', 'video-pause': 'pause', 'set-up': 'sliders-horizontal', 's-unfold': 'panel-left-open',
    's-open': 'panel-left-open', 's-fold': 'panel-left-close', 's-management': 'folder-kanban',
    's-finance': 'calculator', 's-custom': 'users', 'mobile-phone': 'smartphone', 'document-checked': 'file-check',
    'data-line': 'chart-line', 'close': 'x', 'chat-dot-round': 'message-square', 'chat-dot-square': 'message-square',
    'camera': 'camera', 'arrow-right': 'chevron-right', 'arrow-left': 'chevron-left', 'arrow-up': 'chevron-up',
    'arrow-down': 'chevron-down', 'view': 'eye', 'time': 'clock', 'setting': 'settings', 's-tools': 'wrench',
    's-shop': 'shopping-cart', 's-promotion': 'send', 's-operation': 'sliders-horizontal', 's-home': 'house',
    's-grid': 'layout-grid', 'flag': 'flag', 's-cooperation': 'pencil-ruler', 'printer': 'printer',
    'postcard': 'id-card', 'picture-outline': 'image', 'notebook-2': 'notebook', 'monitor': 'monitor',
    'microphone': 'mic', 'menu': 'menu', 'megaphone': 'megaphone', 'loading': 'loader-circle', 'guide': 'route',
    'edit-outline': 'square-pen', 'document-copy': 'copy', 'document-add': 'file-plus', 'document': 'file-text',
    'data-board': 'layout-dashboard', 'd-arrow-right': 'chevrons-right', 'd-arrow-left': 'chevrons-left',
    'collection': 'library', 'check': 'check', 'info': 'info', 'question': 'circle-help',
    'success': 'circle-check', 'error': 'circle-x', 'star': 'star', 'star-off': 'star', 'star-on': 'star',
    's-claim': 'file-check', 's-marketing': 'megaphone', 's-goods': 'box', 's-platform': 'layers',
    's-release': 'send', 's-ticket': 'receipt', 's-comment': 'message-square', 's-approval': 'clipboard-check',
    's-date': 'calendar', 's-flag': 'flag', 's-opportunity': 'target',
    # Element 组件内部用到的字形类（分页/选择器/树/日期面板/上传/步骤/图片预览/消息框…）。
    # arrow-* 一律取 chevron-*：这些箭头在 Element 里只出现在分页、切月、穿梭框、表格展开、页签滚动等翻页/展开位，惯例是尖括号。
    'back': 'chevron-left', 'caret-bottom': 'chevron-down', 'caret-left': 'chevron-left', 'caret-right': 'chevron-right',
    'caret-top': 'chevron-up', 'top': 'chevron-up', 'bottom': 'chevron-down', 'more': 'ellipsis',
    'date': 'calendar', 'picture': 'image', 'zoom-in': 'zoom-in', 'zoom-out': 'zoom-out',
    'refresh-left': 'rotate-ccw', 'full-screen': 'maximize', 'c-scale-to-original': 'frame',
    # 常见存量扩展（弹窗 iconClass、动态拼接类名）
    'edit': 'pencil', 'circle-plus': 'circle-plus', 'remove': 'circle-minus', 'delete-solid': 'trash-2',
    'warning-fill': 'triangle-alert',
    # el-input-number 的加减号是组件内拼接出来的（"el-icon-" + ...），静态扫模板扫不到，必须显式对照
    'minus': 'minus',
}

# 桥接样式里与具体字形无关的部分（对位规则写在这里，随生成物一起落盘）
CSS_ALIGN = '''  /* 对位：Element 给输入框前后缀 / 下拉箭头的 <i> 是 25px 宽、靠 line-height 撑高的行内盒，
     1em 的行内块在里面会偏上约 1px——改成 flex 居中。 */
  .el-input__icon, .el-select__caret { display: flex; align-items: center; justify-content: center; }
'''


def load():
    d = json.load(io.open(SRC, encoding='utf-8'))
    return d['_meta'], d['icons']


def guard(meta, icons):
    for name in icons:
        assert re.fullmatch(r'[a-z0-9]+(-[a-z0-9]+)*', name), '图标名须为 kebab-case: ' + name
        for node in icons[name]:
            tag, attrs = node
            assert tag in TAGS, '非法节点标签 %s in %s' % (tag, name)
            for k, v in attrs.items():
                assert isinstance(v, str) and '<' not in v, '属性值异常 %s.%s' % (name, k)
    for el, name in EL_ICON.items():
        assert name in icons, 'EL_ICON 对照目标不存在: %s → %s' % (el, name)
        assert re.fullmatch(r'[a-z0-9]+(-[a-z0-9]+)*', el), 'Element 类名须为小写连字符: ' + el
        assert not re.search(r'^(upload-success|close-tip)$', el), '状态修饰类不是字形，不得收进 EL_ICON: ' + el


def generate_js(meta, icons):
    def js(v):
        return json.dumps(v, ensure_ascii=False)

    lines = [
        '/* ============================================================================',
        '   Protech 图标数据  v%s  —— 由 scripts/icons_sync.py 生成，请勿手改' % meta['version'],
        '   ----------------------------------------------------------------------------',
        '   字形来源：%s（lucide-static v%s，%s）。' % ('Lucide', meta['version'], meta['license']),
        '   许可全文见 src/theme/icons/LICENSE-lucide.txt；只取字形路径数据，不含品牌名与商标。',
        '   源数据：src/theme/icons/lucide.nodes.json；校验/写回：python scripts/icons_sync.py --check | --write。',
        '   渲染：PtIcon 统一给 fill=none / stroke=currentColor / 描边 1.75 / 圆头圆角，尺寸默认 16。',
        '   同一源数据还生成 src/styles/protech-icons.css（Element 图标字体桥接）。',
        '   ========================================================================== */',
        '',
        "export const ICON_VERSION = '%s'" % meta['version'],
        '',
        '/** name → [标签, 属性][]（24×24 视图框）；名称取 Lucide 原名（kebab-case，个别为 Lucide 仍提供的别名） */',
        'export const ICONS = {',
    ]
    for name in sorted(icons):
        nodes = ', '.join('[%s, %s]' % (js(t), js(a)) for t, a in icons[name])
        lines.append('  %s: [%s],' % (js(name), nodes))
    lines += [
        '}',
        '',
        '/** Element UI 2.15 图标字体类名（去掉 el-icon- 前缀）→ 本图标集名称。',
        ' *  存量 <i class="el-icon-plus"> / icon="el-icon-plus" 不改模板即由 protech-icons.css 桥接成线框字形；',
        ' *  新代码直接用 <pt-icon name="plus" />。取语义最近的线框字形。 */',
        'export const EL_ICON = {',
    ]
    for el in sorted(EL_ICON):
        lines.append('  %s: %s,' % (js(el), js(EL_ICON[el])))
    lines += ['}', '']
    return '\n'.join(lines)


def _data_uri(nodes):
    """字形 → data URI。只取图形节点：lucide.nodes.json 是扁平列表，<g> 在 PtIcon 里是不带子节点的空组、无视觉效果。"""
    parts = []
    for tag, attrs in nodes:
        if tag == 'g':
            continue
        a = ' '.join('%s="%s"' % (k, v.replace('"', '&quot;')) for k, v in attrs.items())
        parts.append('<%s%s/>' % (tag, (' ' + a) if a else ''))
    svg = ("<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='#000' "
           "stroke-width='2' stroke-linecap='round' stroke-linejoin='round'>%s</svg>" % ''.join(parts))
    return 'url("data:image/svg+xml,%s")' % quote(svg, safe="/:=,;-'()")


def generate_css(meta, icons):
    keys = sorted(EL_ICON)
    sels = ',\n'.join('  ' + ', '.join('.el-icon-%s::before' % k for k in keys[i:i + 6]) for i in range(0, len(keys), 6))
    head = [
        '/* ============================================================================',
        '   Protech 图标桥接  v%s  —— 由 scripts/icons_sync.py 生成，请勿手改' % meta['version'],
        '   ----------------------------------------------------------------------------',
        '   把 Element UI 2.15 的图标字体（el-icon-*）整体换成 Lucide 线框字形：',
        '   存量模板里的 <i class="el-icon-plus"> / icon="el-icon-plus"，以及 Element 组件内部的箭头、',
        '   关闭、对勾等，不改模板即统一成线框语言；颜色仍取元素自身的 color。',
        '   做法：字形的 content 置空，同一伪元素改画「字形 SVG 当遮罩、底色取 currentColor」的方块。',
        '   未对照的类名保持原字体图标；不支持 mask 的浏览器不命中 @supports，同样保留字体图标。',
        '   字形来源与许可同 icons.js（src/theme/icons/LICENSE-lucide.txt）。',
        '   源数据：src/theme/icons/lucide.nodes.json + scripts/icons_sync.py 的 EL_ICON；',
        '   校验/写回：python scripts/icons_sync.py --check | --write。',
        '   ========================================================================== */',
        '',
        '@supports (-webkit-mask-image: url("")) or (mask-image: url("")) {',
        '  /* 已对照的 %d 个类名（与 EL_ICON 一一对应） */' % len(keys),
        sels + ' {',
        '    content: "";',
        '    display: inline-block; width: 1em; height: 1em; vertical-align: -.125em;',
        '    background-color: currentColor;',
        '    -webkit-mask: var(--pt-icon) no-repeat center / contain;',
        '    mask: var(--pt-icon) no-repeat center / contain;',
        '  }',
        '',
    ]
    body = []
    for k in keys:
        body.append('  .el-icon-%s::before { --pt-icon: %s; }' % (k, _data_uri(icons[EL_ICON[k]])))
    return '\n'.join(head) + '\n' + '\n'.join(body) + '\n' + CSS_ALIGN + '}\n'


def read(path):
    return io.open(path, encoding='utf-8').read().replace('\r\n', '\n') if os.path.exists(path) else None


if __name__ == '__main__':
    assert len(sys.argv) == 2 and sys.argv[1] in ('--check', '--write'), __doc__
    meta, icons = load()
    guard(meta, icons)
    outs = [(DST_JS, generate_js(meta, icons)), (DST_CSS, generate_css(meta, icons))]
    stale = [p for p, text in outs if read(p) != text]
    if sys.argv[1] == '--write':
        for p, text in outs:
            io.open(p, 'w', encoding='utf-8', newline='\n').write(text)
        print('已写回 %s（%d 个字形，%d 条 Element 对照）' % (' 与 '.join(os.path.basename(p) for p, _ in outs), len(icons), len(EL_ICON)))
    elif stale:
        print('生成物与源数据不一致：%s —— 请运行 python scripts/icons_sync.py --write' % '、'.join(os.path.basename(p) for p in stale))
        sys.exit(1)
    print('图标生成物与源数据一致（%d 个字形，%d 条 Element 对照）' % (len(icons), len(EL_ICON)))
