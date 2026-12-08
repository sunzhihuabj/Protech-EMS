<template>
  <!-- 红灯预警统计看板（R45，docs/KB-REDLIGHT-ROLES.md）：总量/等级占比（环图）/板分布（条形）/闭环时效（折线）。
       纯 SVG + 主题令牌配色（与 PtSpcChart 同做法，不引入图表依赖）；数据来自 GET /kb/redlights/stats（同 scope 口径）。
       根节点 v-if="stats"：父组件异步取数期间 stats 为 null，直接渲染会读 null.total（运行态实测踩坑） -->
  <div v-if="stats" class="pt-redstats">
    <div class="pt-redstats-cell pt-redstats-total">
      <div class="pt-redstats-num">{{ stats.total }}</div>
      <div class="pt-redstats-lbl">预警总量</div>
      <div class="pt-redstats-sub" :class="{ 'is-bad': overdueCount > 0 }">逾期 {{ overdueCount }}</div>
    </div>

    <div class="pt-redstats-cell">
      <div class="pt-redstats-title">等级占比</div>
      <div class="pt-redstats-flex">
        <svg viewBox="0 0 60 60" class="pt-redstats-donut" role="img" aria-label="等级占比环图">
          <circle cx="30" cy="30" r="22" fill="none" stroke="var(--surface-3, #eee)" stroke-width="12" />
          <circle v-for="seg in donutSegments" :key="seg.key" cx="30" cy="30" r="22" fill="none"
                  :stroke="seg.color" stroke-width="12" :stroke-dasharray="seg.dash"
                  :stroke-dashoffset="seg.offset" transform="rotate(-90 30 30)" />
        </svg>
        <ul class="pt-redstats-legend">
          <li v-for="seg in donutSegments" :key="seg.key">
            <i :style="{ background: seg.color }"></i>{{ seg.label }} {{ seg.value }}
          </li>
        </ul>
      </div>
    </div>

    <div class="pt-redstats-cell pt-redstats-grow">
      <div class="pt-redstats-title">板分布</div>
      <div class="pt-redstats-bars">
        <div v-for="b in boardBars" :key="b.name" class="pt-redstats-bar-row">
          <span class="pt-redstats-bar-name" :title="b.name">{{ b.name }}</span>
          <div class="pt-redstats-bar-track">
            <div class="pt-redstats-bar-fill" :style="{ width: b.pct + '%' }"></div>
          </div>
          <span class="pt-redstats-bar-num">{{ b.count }}</span>
        </div>
        <div v-if="!boardBars.length" class="pt-redstats-empty">暂无预警</div>
      </div>
    </div>

    <div class="pt-redstats-cell">
      <div class="pt-redstats-title">闭环时效<span class="pt-redstats-avg">均值 {{ avgDays }} 天</span></div>
      <svg viewBox="0 0 220 64" class="pt-redstats-line" role="img" aria-label="近 8 周闭环时效折线">
        <polyline :points="linePoints" fill="none" stroke="var(--pri-500, #1F7B8C)" stroke-width="2" />
        <circle v-for="(p, i) in lineDots" :key="i" :cx="p.x" :cy="p.y" r="2.5"
                fill="var(--pri-500, #1F7B8C)" />
        <text v-for="(w, i) in weekLabels" :key="w" :x="16 + i * 27" y="62" class="pt-redstats-tick">{{ w }}</text>
      </svg>
    </div>
  </div>
</template>

<script>
/** 环图几何常量：r=22 周长约 138.2，三段占比按弧长切分 */
const CIRC = 2 * Math.PI * 22

export default {
  name: 'PtRedStats',
  props: {
    stats: { type: Object, default: null }
  },
  computed: {
    overdueCount() {
      return this.stats && this.stats.overdue ? Number(this.stats.overdue) : 0
    },
    severity() {
      const s = (this.stats && this.stats.severity) || {}
      return [
        { key: 'CRITICAL', label: '危急', value: Number(s.CRITICAL) || 0, color: 'var(--danger, #C0392B)' },
        { key: 'HIGH', label: '高', value: Number(s.HIGH) || 0, color: 'var(--warn-ink, #B7791F)' },
        { key: 'MEDIUM', label: '关注', value: Number(s.MEDIUM) || 0, color: 'var(--pri-500, #1F7B8C)' }
      ]
    },
    donutSegments() {
      const total = this.severity.reduce((acc, s) => acc + s.value, 0)
      let offset = 0
      return this.severity.map(s => {
        const len = total === 0 ? 0 : (s.value / total) * CIRC
        const seg = {
          key: s.key, label: s.label, value: s.value, color: s.color,
          dash: len + ' ' + (CIRC - len), offset: -offset
        }
        offset += len
        return seg
      })
    },
    boardBars() {
      const boards = (this.stats && this.stats.boards) || []
      const max = Math.max(1, ...boards.map(b => Number(b.count) || 0))
      return boards.slice(0, 6).map(b => ({
        name: b.name, count: b.count, pct: Math.round(((Number(b.count) || 0) / max) * 100)
      }))
    },
    weeks() {
      return (this.stats && this.stats.closure && this.stats.closure.weeks) || []
    },
    weekLabels() {
      return this.weeks.map(w => String(w.label).slice(-5))
    },
    avgDays() {
      const a = this.stats && this.stats.closure && this.stats.closure.avgDays
      return a == null ? '—' : a
    },
    lineDots() {
      const vals = this.weeks.map(w => Number(w.avgDays) || 0)
      const max = Math.max(1, ...vals)
      return vals.map((v, i) => ({ x: 16 + i * 27, y: 54 - (v / max) * 44 }))
    },
    linePoints() {
      return this.lineDots.map(p => p.x + ',' + p.y).join(' ')
    }
  }
}
</script>

<style scoped>
.pt-redstats { display: flex; gap: 16px; align-items: stretch; padding: 10px 12px; margin-bottom: 10px;
  background: var(--surface); border: 1px solid var(--line); border-radius: var(--r-3, 6px); }
.pt-redstats-cell { min-width: 120px; }
.pt-redstats-grow { flex: 1; min-width: 0; }
.pt-redstats-num { font-size: 24px; font-weight: var(--fw-semibold, 600); line-height: 28px; color: var(--danger, #C0392B);
  font-variant-numeric: tabular-nums; }
.pt-redstats-lbl { font-size: var(--text-xs, 12px); color: var(--ink-3, #999); }
.pt-redstats-sub { font-size: var(--text-xs, 12px); color: var(--ink-3, #999); font-variant-numeric: tabular-nums; }
.pt-redstats-sub.is-bad { color: var(--danger, #C0392B); font-weight: var(--fw-medium, 500); }
.pt-redstats-title { font-size: var(--text-xs, 12px); color: var(--ink-2, #666); margin-bottom: 6px; }
.pt-redstats-avg { margin-left: 8px; color: var(--ink-3, #999); font-variant-numeric: tabular-nums; }
.pt-redstats-flex { display: flex; align-items: center; gap: 10px; }
.pt-redstats-donut { width: 56px; height: 56px; flex: none; }
.pt-redstats-legend { list-style: none; margin: 0; padding: 0; font-size: var(--text-xs, 12px); color: var(--ink-2, #666); }
.pt-redstats-legend li { display: flex; align-items: center; gap: 5px; line-height: 18px; }
.pt-redstats-legend i { width: 8px; height: 8px; border-radius: 2px; flex: none; }
.pt-redstats-bar-row { display: flex; align-items: center; gap: 8px; margin-bottom: 4px; }
.pt-redstats-bar-name { width: 108px; flex: none; font-size: var(--text-xs, 12px); color: var(--ink-2, #666);
  white-space: nowrap; overflow: hidden; text-overflow: ellipsis; text-align: right; }
.pt-redstats-bar-track { flex: 1; height: 8px; background: var(--surface-3, #eee); border-radius: 4px; overflow: hidden; }
.pt-redstats-bar-fill { height: 100%; background: var(--danger, #C0392B); border-radius: 4px; }
.pt-redstats-bar-num { width: 24px; font-size: var(--text-xs, 12px); color: var(--ink-2, #666);
  font-variant-numeric: tabular-nums; }
.pt-redstats-line { width: 220px; height: 64px; }
.pt-redstats-tick { font-size: 8px; fill: var(--ink-4, #bbb); }
.pt-redstats-empty { font-size: var(--text-xs, 12px); color: var(--ink-3, #999); padding: 12px 0; }
</style>
