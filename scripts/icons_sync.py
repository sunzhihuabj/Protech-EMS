# -*- coding: utf-8 -*-
"""Protech 图标数据生成器：src/theme/icons/lucide.nodes.json → src/components/pt/icons.js。

    python scripts/icons_sync.py --check   # 只校验：生成结果与仓库里的 icons.js 逐字节一致，否则 exit 1
    python scripts/icons_sync.py --write   # 写回 icons.js

纪律同 theme_css_sync.py：icons.js 是生成物，改图标 = 改源数据（lucide.nodes.json）后重跑 --write。
字形来源与许可见 icons.js 头部；这里不产生任何字形，只做排版与守卫：
  · 名称必须是 kebab-case，且在 EL_ICON（Element 图标类名对照表）里出现的名称必须存在；
  · 节点只允许 SVG 基本图形标签（防把 <script>/<foreignObject> 之类带进渲染函数）；
  · 属性值不得含 "<"（PtIcon 以属性方式渲染，不做字符串拼接，这里是二道保险）。
"""
import io
import json
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, 'projlife-web', 'src', 'theme', 'icons', 'lucide.nodes.json')
DST = os.path.join(ROOT, 'projlife-web', 'src', 'components', 'pt', 'icons.js')
TAGS = {'path', 'circle', 'rect', 'line', 'polyline', 'polygon', 'ellipse', 'g'}

# Element UI 2.15 图标字体类名（去掉 el-icon- 前缀）→ 本图标集名称。
# 存量模板迁移（<i class="el-icon-plus"> / icon="el-icon-plus"）按此表对照；同一 Element 名只允许一个目标。
# 这里取的是「语义最近」的线框字形，不是形似：Element 的实心图标没有一一对应的线框版。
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
    'camera': 'camera', 'arrow-right': 'arrow-right', 'arrow-left': 'arrow-left', 'arrow-up': 'chevron-up',
    'arrow-down': 'chevron-down', 'view': 'eye', 'time': 'clock', 'setting': 'settings', 's-tools': 'wrench',
    's-shop': 'shopping-cart', 's-promotion': 'send', 's-operation': 'sliders-horizontal', 's-home': 'house',
    's-grid': 'layout-grid', 'flag': 'flag', 's-cooperation': 'pencil-ruler', 'printer': 'printer',
    'postcard': 'id-card', 'picture-outline': 'image', 'notebook-2': 'notebook', 'monitor': 'monitor',
    'microphone': 'mic', 'menu': 'menu', 'megaphone': 'megaphone', 'loading': 'loader-circle', 'guide': 'route',
    'edit-outline': 'square-pen', 'document-copy': 'copy', 'document-add': 'file-plus', 'document': 'file-text',
    'data-board': 'layout-dashboard', 'd-arrow-right': 'chevrons-right', 'd-arrow-left': 'chevrons-left',
    'collection': 'library', 'check': 'check', 'info': 'info', 'question': 'circle-help',
    'success': 'circle-check', 'error': 'circle-alert', 'star': 'star', 'star-off': 'star',
    's-claim': 'file-check', 's-marketing': 'megaphone', 's-goods': 'box', 's-platform': 'layers',
    's-release': 'send', 's-ticket': 'receipt', 's-comment': 'message-square', 's-approval': 'clipboard-check',
    's-date': 'calendar', 's-flag': 'flag', 's-opportunity': 'target',
}


def load():
    d = json.load(io.open(SRC, encoding='utf-8'))
    return d['_meta'], d['icons']


def generate(meta, icons):
    for name in icons:
        assert re.fullmatch(r'[a-z0-9]+(-[a-z0-9]+)*', name), '图标名须为 kebab-case: ' + name
        for node in icons[name]:
            tag, attrs = node
            assert tag in TAGS, '非法节点标签 %s in %s' % (tag, name)
            for k, v in attrs.items():
                assert isinstance(v, str) and '<' not in v, '属性值异常 %s.%s' % (name, k)
    for el, name in EL_ICON.items():
        assert name in icons, 'EL_ICON 对照目标不存在: %s → %s' % (el, name)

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
        ' *  存量模板迁移（<i class="el-icon-plus"> / icon="el-icon-plus"）按此表对照，取语义最近的线框字形。 */',
        'export const EL_ICON = {',
    ]
    for el in sorted(EL_ICON):
        lines.append('  %s: %s,' % (js(el), js(EL_ICON[el])))
    lines += ['}', '']
    return '\n'.join(lines)


if __name__ == '__main__':
    assert len(sys.argv) == 2 and sys.argv[1] in ('--check', '--write'), __doc__
    meta, icons = load()
    text = generate(meta, icons)
    current = io.open(DST, encoding='utf-8').read().replace('\r\n', '\n') if os.path.exists(DST) else None
    if sys.argv[1] == '--write':
        io.open(DST, 'w', encoding='utf-8', newline='\n').write(text)
        print('已写回 icons.js（%d 个字形，%d 条 Element 对照）' % (len(icons), len(EL_ICON)))
    elif current != text:
        print('icons.js 与源数据不一致：请运行 python scripts/icons_sync.py --write')
        sys.exit(1)
    print('icons.js 与源数据一致（%d 个字形，%d 条 Element 对照）' % (len(icons), len(EL_ICON)))
