<template>
  <!-- 台账列表的表格段（UID-02 §七 / UID-04 §四）：
       表头 40 / 行高 --row-h 三档 / 禁斑马纹 / 固定首末列 / 空态三型+主行动 / 脱敏 ***
       R43 控制台重设计：工具条与分页带是卡片内的两条带（内边距同卡片内容），表格左右下出血到卡片边
       （出血规则在 protech-console.css §7）；固定在右的操作列按内容实测自适应宽度，行内操作不再折成多行。 -->
  <div class="pt-table">
    <!-- 工具条：有选中行时整条换成批量条（计数 + slot batch + 取消选择）；否则有 toolbar 插槽才占位 -->
    <div v-if="selectedCount > 0" class="pt-table-toolbar pt-table-batch">
      已选 {{ selectedCount }} 条（跨 {{ batchPages }} 页）
      <slot name="batch" :rows="selectedRows" :count="selectedCount" />
      <el-button type="text" size="mini" @click="clearSelection">取消选择</el-button>
    </div>
    <div v-else-if="$scopedSlots.toolbar" class="pt-table-toolbar">
      <div class="pt-table-toolbar-main"><slot name="toolbar" /></div>
    </div>

    <!-- 表格：首屏骨架（loading 且无数据时替代转圈遮罩），翻页遮罩仍走 v-loading -->
    <div v-if="loading && data.length === 0" class="pt-skeleton" aria-busy="true" aria-label="加载中">
      <div class="pt-skeleton-row pt-skeleton-row--head">
        <span v-for="(c, i) in skeletonCols" :key="'sh' + i" :style="{ width: c }"></span>
      </div>
      <div v-for="r in 5" :key="'sr' + r" class="pt-skeleton-row">
        <span v-for="(c, i) in skeletonCols" :key="'sc' + i" :style="{ width: c }"></span>
      </div>
    </div>
    <el-table v-else ref="table" :data="data" v-loading="loading" :row-key="rowKey"
              :height="height" size="small" highlight-current-row
              :empty-text="' '" @sort-change="onSort" @selection-change="onSelection"
              @row-click="row => $emit('row-click', row)"
              :aria-label="ariaLabel" :aria-busy="String(loading)">
      <el-table-column v-if="selectable" type="selection" width="44" />
      <el-table-column v-for="col in columns" :key="col.prop" :prop="col.prop"
                       :label="col.label + (isMasked(col) ? '（无查看权限）' : '')"
                       :width="col.width" :min-width="col.minWidth || (col.type === 'money' ? 120 : undefined)"
                       :align="col.align || alignOf(col)" :sortable="col.sortable || false"
                       :fixed="col.fixed" :class-name="col.wrap ? 'pt-cell-wrap' : undefined"
                       :show-overflow-tooltip="col.type !== 'action' && !col.wrap">
        <template slot-scope="{ row, $index }">
          <slot v-if="$scopedSlots['cell-' + col.prop]" :name="'cell-' + col.prop"
                :row="row" :value="row[col.prop]" :$index="$index" />
          <template v-else-if="isMasked(col)">
            <span class="pl-masked-val" aria-label="无查看权限">***</span>
          </template>
          <template v-else>{{ render(row, col) }}</template>
        </template>
      </el-table-column>
      <el-table-column v-if="$scopedSlots.actions" label="操作" :width="actionsWidth" fixed="right"
                       class-name="pt-table-actions">
        <template slot-scope="{ row }"><slot name="actions" :row="row" /></template>
      </el-table-column>
      <!-- 空态（FR-SYS-24 三型：蓝图插画 + 主文案 16 + 说明 12 + 主行动 32；禁"暂无数据"裸文案） -->
      <template slot="empty">
        <pt-empty :type="emptyType" :title="emptyTitle" :hint="emptyHint">
          <el-button v-if="emptyActionText" size="small" type="primary"
                     @click="$emit('empty-action')">{{ emptyActionText }}</el-button>
          <el-button v-if="emptyType === 'no-result'" size="small" @click="$emit('empty-action')">清除筛选</el-button>
        </pt-empty>
      </template>
    </el-table>

    <!-- 分页：左总数/每页条数，右页码器 -->
    <div class="pt-table-pager">
      <span class="pt-total">共 {{ totalLabel }} 条</span>
      <el-select :value="page.pageSize" size="mini" style="width: 96px"
                 @input="v => change({ pageNum: 1, pageSize: v })">
        <el-option v-for="s in [20, 50, 100, 200]" :key="s" :value="s" :label="s + ' 条/页'" />
      </el-select>
      <div class="spacer"></div>
      <el-pagination background layout="prev, pager, next, jumper" :total="totalCount"
                     :page-size="page.pageSize" :current-page.sync="currentPage"
                     @current-change="p => change({ pageNum: p, pageSize: page.pageSize })" />
    </div>
  </div>
</template>

<script>
/** 金额/数量/日期/编码一律 tabular（UID-01 §二 强制清单）；列宽策略 编码120|名称flex200|日期112|金额120|状态96|操作自适应 */
import PtEmpty from './PtEmpty.vue'

const ACTION_MIN = 88
const ACTION_MAX = 420

export default {
  name: 'PtTable',
  components: { PtEmpty },
  props: {
    columns: { type: Array, required: true },
    data: { type: Array, default: () => [] },
    loading: { type: Boolean, default: false },
    // total 兼容字符串：部分接口（/eng/dispatch 等）把 long 型 total 序列化成字符串，
    // 直接透传给 el-pagination 会每次渲染都告警「Expected Number, got String」
    total: { type: [Number, String], default: 0 },
    page: { type: Object, default: () => ({ pageNum: 1, pageSize: 20 }) },
    rowKey: { type: String, default: 'id' },
    selectable: { type: Boolean, default: false },
    virtual: { type: Boolean, default: false },
    height: { type: [String, Number], default: undefined },
    ariaLabel: { type: String, default: '列表' },
    maskedCols: { type: Array, default: () => [] },
    emptyType: { type: String, default: 'no-data' }, // no-data | no-result | no-scope
    emptyLabel: { type: String, default: '数据' },
    emptyActionText: { type: String, default: '' },
    emptyHint: { type: String, default: '' },
    /** 操作列宽：不传或 0 = 按内容实测自适应；页面需要钉死宽度时传数值（px） */
    actionWidth: { type: Number, default: 0 }
  },
  watch: {
    // R36（评审两轮点名+G2 记录）：父组件筛选重置 page.pageNum 后同步 pager 高亮——
    // 原实现 currentPage 仅初始化一次，外部 page 变更不回发导致 pager 显示滞后
    'page.pageNum'(v) {
      this.currentPage = v
    },
    data() {
      this.$nextTick(this.fitActions)
    },
    loading(v) {
      if (!v) this.$nextTick(this.fitActions)
    }
  },
  data() {
    return { selectedRows: [], currentPage: this.page.pageNum, autoActionW: 0 }
  },
  computed: {
    selectedCount() { return this.selectedRows.length },
    batchPages() { return Math.max(1, Math.ceil(this.selectedCount / this.page.pageSize)) },
    /** 骨架列宽：有 width 用 width，money/num/日期给短条，其余 flex 长条 */
    skeletonCols() {
      return this.columns.map(c => {
        if (c.width) return Math.min(c.width, 160) + 'px'
        if (c.type === 'money') return '110px'
        if (c.type === 'num') return '80px'
        if (c.type === 'action') return '88px'
        return '22%'
      })
    },
    actionsWidth() { return this.actionWidth || this.autoActionW || ACTION_MIN },
    totalCount() { return Number(this.total) || 0 },
    totalLabel() { return this.totalCount > 50000 ? '约 ' + this.totalCount : this.totalCount },
    emptyTitle() {
      return { 'no-data': '还没有' + this.emptyLabel, 'no-result': '没有符合条件的' + this.emptyLabel, 'no-scope': '你的数据范围下暂无数据' }[this.emptyType]
    }
  },
  methods: {
    isMasked(col) { return col.masked || this.maskedCols.indexOf(col.prop) !== -1 },
    alignOf(col) { return ['money', 'num'].indexOf(col.type) !== -1 ? 'right' : undefined },
    render(row, col) {
      const v = row[col.prop]
      if (v === null || v === undefined || v === '') {
        return '—' // 无值（--ink-3，aria 由 formatter 出口统一，UID-00 A-06）
      }
      if (col.type === 'money') return Number(v).toLocaleString('zh-CN', { minimumFractionDigits: 2 })
      return v
    },
    /**
     * 操作列自适应：量本页各行操作格的内容宽（单元格 white-space: nowrap），取最大值加右内边距与余量。
     * 只增不减——翻页后行内操作变少时列宽不回缩，表格不左右跳；页面指定 actionWidth 时跳过。
     * scrollWidth 含左内边距、不含右内边距，所以补一个 --cell-px。
     */
    fitActions() {
      if (this.actionWidth || !this.$scopedSlots.actions || !this.$el) return
      let max = 0
      this.$el.querySelectorAll('.el-table__body-wrapper tbody td.pt-table-actions > .cell').forEach(c => {
        max = Math.max(max, Math.ceil(c.scrollWidth))
      })
      if (!max) return
      const pad = parseFloat(getComputedStyle(this.$el).getPropertyValue('--cell-px')) || 12
      const w = Math.min(ACTION_MAX, Math.max(ACTION_MIN, max + pad + 8))
      if (w > this.autoActionW) this.autoActionW = w
    },
    change(p) { this.currentPage = p.pageNum; this.$emit('page-change', p) },
    onSort({ prop, order }) { this.$emit('sort-change', { prop, order }) },
    onSelection(rows) { this.selectedRows = rows; this.$emit('selection-change', rows) },
    clearSelection() { this.$refs.table.clearSelection() }
  }
}
</script>

<style scoped>
.pt-table { display: flex; flex-direction: column; overflow: hidden; }
/* 工具条 / 分页带：内边距跟卡片内容对齐（--card-pad：标准 20 / 紧凑 16） */
.pt-table-toolbar { min-height: 52px; display: flex; align-items: center; padding: 10px var(--card-pad, 20px); }
.pt-table-toolbar-main { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; width: 100%; }
.pt-table-toolbar-main ::v-deep .spacer, .pt-table-pager .spacer { flex: 1; }
/* 批量条：主色浅底整条带（占工具条的位置，不浮在表头上） */
.pt-table-batch { gap: 8px; font-size: var(--text-sm); color: var(--ink); background: var(--pri-soft); }
.pt-table-batch ::v-deep .el-button { margin-left: 8px; }
.pt-table-pager {
  min-height: 52px; display: flex; align-items: center; gap: 12px;
  padding: 0 var(--card-pad, 20px); border-top: 1px solid var(--line);
}
.pt-total { font-size: var(--text-xs); color: var(--ink-3); font-variant-numeric: tabular-nums; }
/* R29-UI：数字/金额列等宽数字——纵向读数不跳动（tabular-nums 对非数字字形无影响，安全全局） */
.pt-table .el-table .cell { font-variant-numeric: tabular-nums; }

/* R44：长文本列（JSON 配置、说明）可设 wrap: true——单元格内折行完整展示，不截断成一行省略号 */
.pt-table ::v-deep .pt-cell-wrap .cell { white-space: normal; overflow-wrap: anywhere; }
/* 首屏骨架（shimmer 扫光走令牌色，禁自创 hex） */
.pt-skeleton { padding: 4px 0; }
.pt-skeleton-row { display: flex; gap: 16px; padding: 0 var(--cell-px, 12px); margin: 12px 0; }
.pt-skeleton-row--head span { height: 10px; opacity: .7; }
.pt-skeleton-row span {
  display: inline-block; height: 14px; border-radius: var(--r-1, 4px);
  background: linear-gradient(90deg, var(--surface-2, var(--line)) 25%, var(--row-hover, var(--line-2)) 50%, var(--surface-2, var(--line)) 75%);
  background-size: 400% 100%; animation: pt-skel 1.4s ease infinite;
}
@keyframes pt-skel { 0% { background-position: 100% 0; } 100% { background-position: -100% 0; } }
@media (prefers-reduced-motion: reduce) {
  .pt-skeleton-row span { animation: none; }
}
</style>
