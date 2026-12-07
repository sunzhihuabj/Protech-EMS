<template>
  <div class="pl-page">
    <el-card shadow="never" :body-style="{ padding: '16px' }">
      <!-- ① PtFilterBar 筛选（grep AuditLogController：GET /api/v1/system/logs 支持
           PageReq + module/action/targetType/targetId（均 eq 精确）——四个筛选全部对齐；
           R34 的 LOG_MODULE 字典下拉保留并修复挂载：字典常量/函数必须 data/methods 挂载，
           Vue2 模板不解析模块导入） -->
      <pt-filter-bar :fields="filterFields" :model.sync="query" collapsed @search="onFilter" @reset="onFilter" />

      <!-- ②③④ PtTable：total 接 body.data.total；时间列 fmtShort（UID-03 列表短格式口径）；
           pt-table 无 expand 列，原 before/after JSON 展开改为行点击详情抽屉（查看能力不降级）；
           审计只读，禁改禁删（03 册 §七） -->
      <pt-table :columns="columns" :data="records" :loading="loading" :total="total"
                :page.sync="page" @page-change="onPage" @row-click="showDetail"
                aria-label="操作日志" empty-type="no-result" empty-label="日志"
                empty-hint="可调整筛选条件后重试">
        <template slot="toolbar">
          <span class="pt-muted">审计日志（只读，禁改禁删，03 册 §七；点击行查看 before/after JSON）</span>
        </template>
        <template slot="cell-createdAt" slot-scope="{ row }">{{ fmtShort(row.createdAt) }}</template>
        <template slot="cell-module" slot-scope="{ row }">
          {{ row.module ? dictLabel(LOG_MODULE, row.module) : '—' }}
        </template>
      </pt-table>
    </el-card>

    <el-drawer :visible.sync="detailDrawer" size="45%" :title="detail ? '日志详情 · ' + detail.action : '日志详情'">
      <div style="padding: 0 16px" v-if="detail">
        <el-descriptions :column="2" size="small" border>
          <el-descriptions-item label="时间">{{ fmtDateTime(detail.createdAt) }}</el-descriptions-item>
          <el-descriptions-item label="操作人">{{ detail.userName }}</el-descriptions-item>
          <el-descriptions-item label="模块">{{ detail.module ? dictLabel(LOG_MODULE, detail.module) : '—' }}</el-descriptions-item>
          <el-descriptions-item label="动作">{{ detail.action }}</el-descriptions-item>
          <el-descriptions-item label="对象类型">{{ detail.targetType }}</el-descriptions-item>
          <el-descriptions-item label="对象">{{ detail.targetId }}</el-descriptions-item>
          <el-descriptions-item label="IP">{{ detail.ip }}</el-descriptions-item>
          <el-descriptions-item label="traceId">{{ detail.traceId }}</el-descriptions-item>
        </el-descriptions>
        <div class="json-box">
          <p><b>before：</b><code>{{ pretty(detail.beforeJson) }}</code></p>
          <p><b>after：</b><code>{{ pretty(detail.afterJson) }}</code></p>
        </div>
      </div>
    </el-drawer>
  </div>
</template>

<script>
import http from '@/api/request'
import { PtFilterBar, PtTable } from '@/components/pt'
import { dictOptions, dictLabel, LOG_MODULE } from '@/dicts/common'
import { fmtShort, fmtDateTime } from '@/utils/format'

export default {
  name: 'LogsPage',
  components: { PtFilterBar, PtTable },
  data() {
    return {
      // Vue2 模板不解析模块导入：模板用到的字典常量必须挂 data（R34 静默失效教训）
      LOG_MODULE,
      // R44：traceId 是 32 位等宽十六进制（约 230 宽），原 200 宽被截成省略号；其余列各让出一点
      columns: [
        { prop: 'createdAt', label: '时间', width: 130 },
        { prop: 'userName', label: '操作人', width: 110 },
        { prop: 'module', label: '模块', width: 110 },
        { prop: 'action', label: '动作', width: 150 },
        { prop: 'targetType', label: '对象类型', width: 120 },
        { prop: 'targetId', label: '对象', width: 140 },
        { prop: 'ip', label: 'IP', width: 130 },
        { prop: 'traceId', label: 'traceId', minWidth: 254 }
      ],
      records: [],
      total: 0,
      loading: false,
      query: { pageNum: 1, pageSize: 20, module: '', action: '', targetType: '', targetId: '' },
      page: { pageNum: 1, pageSize: 20 },
      detail: null,
      detailDrawer: false
    }
  },
  computed: {
    filterFields() {
      return [
        // 模块：LOG_MODULE 字典（与 sys_operation_log.module 取值域一致，R34 下拉保留）
        { prop: 'module', label: '模块', type: 'select', options: dictOptions(LOG_MODULE) },
        { prop: 'action', label: '动作' },
        { prop: 'targetType', label: '对象类型' },
        { prop: 'targetId', label: '对象' }
      ]
    }
  },
  mounted() {
    this.load()
  },
  methods: {
    // 模板挂载（R34 教训）
    fmtShort, fmtDateTime, dictLabel,
    onPage(p) { this.query.pageNum = p.pageNum; this.query.pageSize = p.pageSize; this.load() },
    onFilter() { this.query.pageNum = 1; this.page.pageNum = 1; this.load() },
    load() {
      this.loading = true
      // 空串不进 URL（后端 StringUtils.hasText 判空，eq 精确匹配）
      const params = { pageNum: this.query.pageNum, pageSize: this.query.pageSize }
      if (this.query.module) params.module = this.query.module
      if (this.query.action) params.action = this.query.action
      if (this.query.targetType) params.targetType = this.query.targetType
      if (this.query.targetId) params.targetId = this.query.targetId
      http.get('/system/logs', { params }).then(body => {
        this.records = (body.data && body.data.records) || []
        this.total = (body.data && body.data.total) || 0
      }).catch(e => this.$showError(e)).finally(() => { this.loading = false })
    },
    showDetail(row) {
      this.detail = row
      this.detailDrawer = true
    },
    pretty(json) {
      if (!json) return '—'
      try {
        return JSON.stringify(JSON.parse(json), null, 2)
      } catch (e) {
        return json
      }
    }
  }
}
</script>

<style scoped>
.json-box { padding: 8px 24px; font-size: 12px; }
.json-box code { white-space: pre-wrap; word-break: break-all; color: var(--ink-2); }
</style>
