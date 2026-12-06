<template>
  <!-- 筛选区（UID-01 §7.1 / UID-02 §七 段1）：折叠态只露前 2 行 × 4 项；
       已生效但被折叠的条件以 Tag 列入"已选："行（防"隐形过滤"）；查询条件由页面写入 URL。
       R32 修复：原 v-show="!collapsed || expanded" 在 collapsed=true 时连首行都隐藏且无展开入口
       （visibleFields 的 slice 已承担折叠语义，首两行恒显示、超出字段进"已选"行）——移除该条件。
       R43 控制台重设计：查询/重置/展开与字段同一行（原按钮组单独占一行）；
       原「+N 项筛选」与「展开筛选」是同一个开关的两个入口，合并为一个。 -->
  <div class="pt-filter">
    <div class="pt-filter-row">
      <el-form inline size="small" @submit.native.prevent>
        <el-form-item v-for="f in visibleFields" :key="f.prop" :label="f.label">
          <el-select v-if="f.type === 'select'" v-model="model[f.prop]" clearable filterable
                     :multiple="f.multiple === true" :collapse-tags="f.multiple === true"
                     :placeholder="f.label" style="min-width: 160px; flex: 0 1 auto" @change="$emit('search', model)">
            <el-option v-for="o in f.options || []" :key="o.value" :value="o.value" :label="o.label" />
          </el-select>
          <el-date-picker v-else-if="f.type === 'daterange'" v-model="model[f.prop]" type="daterange"
                          value-format="yyyy-MM-dd" range-separator="至" :start-placeholder="f.startLabel || f.label + '起'"
                          :end-placeholder="f.endLabel || f.label + '止'" style="min-width: 240px; flex: 0 1 auto"
                          @change="$emit('search', model)" />
          <el-date-picker v-else-if="f.type === 'date'" v-model="model[f.prop]" type="date"
                          value-format="yyyy-MM-dd" :placeholder="f.label" style="min-width: 150px; flex: 0 1 auto"
                          @change="$emit('search', model)" />
          <el-input v-else v-model.trim="model[f.prop]" :placeholder="f.label" style="min-width: 200px; flex: 0 1 auto"
                    @keyup.enter.native="$emit('search', model)" />
        </el-form-item>
      </el-form>

      <div class="pt-filter-actions">
        <el-button size="small" type="primary" @click="$emit('search', model)"><pt-icon name="search" :size="14" />查询</el-button>
        <el-button size="small" @click="reset">重置</el-button>
        <el-button v-if="collapsible" type="text" size="mini" :aria-expanded="String(expanded)" @click="toggleExpand">
          {{ expanded ? '收起筛选' : '展开筛选（' + hiddenCount + ' 项）' }}
        </el-button>
      </div>
    </div>

    <!-- "已选："行：折叠隐藏但已生效的条件可见 -->
    <div v-if="collapsed && !expanded && activeHidden.length" class="pt-filter-chosen">
      <span class="pt-filter-chosen-label">已选：</span>
      <el-tag v-for="f in activeHidden" :key="f.prop" size="mini" closable
              @close="clearField(f)">{{ f.label }}: {{ model[f.prop] }}</el-tag>
    </div>
  </div>
</template>

<script>
export default {
  name: 'PtFilterBar',
  props: {
    fields: { type: Array, required: true },
    model: { type: Object, required: true },
    maxRows: { type: Number, default: 2 },
    collapsed: { type: Boolean, default: true },
    dirty: { type: Boolean, default: false }
  },
  data() {
    return { expanded: !this.collapsed }
  },
  computed: {
    collapsible() { return this.fields.length > this.perRow * this.maxRows },
    perRow() { return 4 },
    visibleFields() { return this.expanded ? this.fields : this.fields.slice(0, this.perRow * this.maxRows) },
    hiddenCount() { return Math.max(0, this.fields.length - this.perRow * this.maxRows) },
    activeHidden() {
      return this.fields.slice(this.perRow * this.maxRows)
        .filter(f => this.model[f.prop] !== undefined && this.model[f.prop] !== '' && this.model[f.prop] !== null)
    }
  },
  methods: {
    toggleExpand() {
      this.expanded = !this.expanded
      this.$emit('collapse-change', this.expanded)
    },
    clearField(f) {
      this.model[f.prop] = ''
      this.$emit('search', this.model)
    },
    reset() {
      this.fields.forEach(f => { this.model[f.prop] = '' })
      this.$emit('reset')
      this.$emit('search', this.model)
    }
  }
}
</script>

<style scoped>
/* 字段与按钮同一行：el-form 用 display:contents 让各 el-form-item 直接成为本行的 flex 项 */
.pt-filter-row { display: flex; align-items: flex-start; flex-wrap: wrap; gap: 8px; }
.pt-filter-row ::v-deep .el-form--inline { display: contents; }
.pt-filter-row ::v-deep .el-form-item { margin: 0 0 12px; }
.pt-filter-chosen { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; margin: -4px 0 12px; }
.pt-filter-chosen-label { font-size: var(--text-xs, 12px); color: var(--ink-3); }
.pt-filter-actions { display: flex; align-items: center; gap: 8px; margin-bottom: 12px; }
.pt-filter-actions ::v-deep .el-button + .el-button { margin-left: 0; }
</style>
