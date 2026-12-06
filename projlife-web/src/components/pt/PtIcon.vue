<script>
/**
 * PtIcon —— 线框图标（R43 控制台重设计）。字形数据见 icons.js（Lucide 子集，许可与来源写在文件头）。
 *
 * 用法：<pt-icon name="search" />              默认 16px，颜色随 currentColor（挂在文字/按钮/菜单项上即可）
 *       <pt-icon name="plus" :size="18" />     size 接数字（px）或带单位字符串
 *       <pt-icon name="bell" label="消息中心" /> 有语义时传 label（读屏可读）；纯装饰不传（自动 aria-hidden）
 * 描边默认 1.75（24 视图框）；Element 存量图标类名的对照见 icons.js 的 EL_ICON。
 *
 * 用渲染函数而不是模板：path/circle 等必须落在 SVG 命名空间，模板里的动态 <component :is> 会建成
 * HTML 命名空间的未知元素而不显示。全局注册见 main.js。
 */
import { ICONS } from './icons'

const FALLBACK = 'circle-alert'

export default {
  name: 'PtIcon',
  props: {
    name: { type: String, required: true },
    size: { type: [Number, String], default: 16 },
    stroke: { type: [Number, String], default: 1.75 },
    label: { type: String, default: '' }
  },
  render(h) {
    const nodes = ICONS[this.name]
    if (!nodes && process.env.NODE_ENV !== 'production') {
      console.error('[pt-icon] 未登记的图标名:', this.name)
    }
    const px = typeof this.size === 'number' ? this.size + 'px' : this.size
    const kids = (nodes || ICONS[FALLBACK]).map(n => h(n[0], { attrs: n[1] }))
    if (this.label) kids.unshift(h('title', this.label))
    return h('svg', {
      class: 'pt-icon',
      style: { width: px, height: px },
      attrs: {
        viewBox: '0 0 24 24',
        fill: 'none',
        stroke: 'currentColor',
        'stroke-width': this.stroke,
        'stroke-linecap': 'round',
        'stroke-linejoin': 'round',
        focusable: 'false',
        role: this.label ? 'img' : null,
        'aria-label': this.label || null,
        'aria-hidden': this.label ? null : 'true'
      }
    }, kids)
  }
}
</script>
