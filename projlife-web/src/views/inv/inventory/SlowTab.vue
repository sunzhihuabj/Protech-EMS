<template>
  <div>
    <!-- ①②③④ 四段范式（模式=scm/PurchaseOrder）：el-table→pt-table。
         呆滞台账：GET /inv/slow-moving 为全量 List（SlowMovingController.list 无分页实参，仅 status 可选）
         → 前端切片分页，total=slowList.length；确认/处置操作保留 -->
    <pt-table :columns="slowColumns" :data="pagedSlow" :loading="slowLoading" :total="slowList.length"
              :page.sync="slowPage" @page-change="onSlowPage"
              aria-label="呆滞台账" empty-type="no-data" empty-label="呆滞台账"
              empty-action-text="登记呆滞" @empty-action="openSlow">
      <template slot="toolbar">
        <el-button v-permission="'inv:slow:manage'" size="small" type="primary" icon="el-icon-plus" @click="openSlow">登记呆滞</el-button>
        <el-button size="small" icon="el-icon-refresh" @click="loadSlow">刷新</el-button>
      </template>
      <template slot="cell-responsibility" slot-scope="{ row }">
        <!-- E-38 责任归因中文化（dictLabel 已 methods 挂载，R34/R35-3 教训） -->
        {{ dictLabel(respDict, row.responsibility) }}
      </template>
      <template slot="cell-status" slot-scope="{ row }">
        <!-- B1：呆滞状态权威值 CANDIDATE/CONFIRMED/DISPOSING/DISPOSED；字典常量 data 挂载 -->
        <pt-status-tag :value="row.status" :dict="slowStatusDict" />
      </template>
      <template slot="actions" slot-scope="{ row }">
        <el-button v-if="row.status === 'CANDIDATE'" size="mini" type="text" @click.stop="confirmSlow(row)">确认（需归因）</el-button>
        <el-button v-if="row.status === 'CONFIRMED'" size="mini" type="text" @click.stop="dispose(row)">发起处置</el-button>
      </template>
    </pt-table>

    <!-- SPRINT-UID-R15：处置单台账（审批 L1/L2/L3 + 完成回填）——修复"发起后无审批/完成入口"断链 -->
    <h4 class="inv-sub">处置单（DP 编号 · E-39 方式 · A-31 分级审批）</h4>
    <!-- 处置单：GET /inv/slow-moving/disposals 为全量 List（disposals() 无分页实参）
         → 前端切片分页，total=disposalList.length；审批/完成操作保留 -->
    <pt-table :columns="disposalColumns" :data="pagedDisposals" :loading="disposalLoading" :total="disposalList.length"
              :page.sync="disposalPage" @page-change="onDisposalPage"
              aria-label="处置单台账" empty-type="no-data" empty-label="处置单">
      <template slot="toolbar">
        <el-button size="small" icon="el-icon-refresh" @click="loadDisposals">刷新</el-button>
      </template>
      <template slot="cell-method" slot-scope="{ row }">
        <!-- E-39 处置方式中文化（dictLabel methods 挂载） -->
        {{ dictLabel(methodDict, row.method) }}
      </template>
      <template slot="cell-status" slot-scope="{ row }">
        <!-- 状态由审批/完成时间戳推导（行无独立 status 字段，保留原三态 tag） -->
        <el-tag v-if="row.disposedAt" size="mini" type="success">已完成</el-tag>
        <el-tag v-else-if="row.approvedAt" size="mini" type="warning">待完成</el-tag>
        <el-tag v-else size="mini" type="danger">待审批</el-tag>
      </template>
      <template slot="actions" slot-scope="{ row }">
        <el-button v-if="!row.approvedAt" size="mini" type="text" class="inv-act"
                   v-permission="'inv:slow:manage'" @click.stop="approveDisposal(row)">审批</el-button>
        <el-button v-if="row.approvedAt && !row.disposedAt" size="mini" type="text" class="inv-act"
                   v-permission="'inv:slow:manage'" @click.stop="completeDisposal(row)">完成</el-button>
        <span v-if="row.disposedAt" class="pl-empty-val">—</span>
      </template>
    </pt-table>

    <!-- 呆滞登记弹窗（简化：E-38 归因在确认时落库） -->
    <el-dialog :close-on-click-modal="false" title="登记呆滞（CANDIDATE，AI 扫描亦可产出）" :visible.sync="slowDialog" width="460px">
      <el-form ref="slowFormBox" :model="slowForm" :rules="slowRules" label-width="110px" size="small">
        <el-form-item label="物料" prop="materialId" required>
          <el-select v-model="slowForm.materialId" filterable style="width: 100%">
            <el-option v-for="m in materials" :key="m.id" :value="m.id" :label="(m.materialCode || '') + ' ' + (m.materialName || '')" />
          </el-select>
        </el-form-item>
        <el-form-item label="数量" prop="qty" required><el-input v-model.trim="slowForm.qty" /></el-form-item>
        <el-form-item label="责任(E-38)">
          <el-select v-model="slowForm.responsibility" style="width: 100%">
            <el-option v-for="r in respOptions" :key="r.value" :value="r.value" :label="r.label" />
          </el-select>
        </el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="slowDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="registerSlow">登记</el-button>
      </div>
    </el-dialog>

    <!-- 处置弹窗 -->
    <el-dialog :close-on-click-modal="false" title="发起处置（E-39，DP 编号）" :visible.sync="disposeDialog" width="460px">
      <el-form label-width="110px" size="small">
        <el-form-item label="处置方式" required>
          <el-select v-model="disposeForm.method" style="width: 100%">
            <el-option v-for="m in methodOptions" :key="m.value" :value="m.value" :label="m.label" />
          </el-select>
        </el-form-item>
        <el-form-item label="数量" required><el-input v-model.trim="disposeForm.qty" /></el-form-item>
        <el-form-item label="预期金额"><el-input v-model.trim="disposeForm.expectAmount" /></el-form-item>
        <el-form-item label="备注"><el-input v-model="disposeForm.remark" /></el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="disposeDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="createDisposal">发起</el-button>
      </div>
    </el-dialog>
  </div>
</template>

<script>
import http, { showError } from '@/api/request'
import { PtTable, PtStatusTag } from '@/components/pt'
// B1：状态字典单一来源（E-38 责任归因 / E-39 处置方式 / 呆滞状态机）；常量 data 挂载（R34/R35-3 教训）
import { SLOW_STATUS, SLOW_RESPONSIBILITY, DISPOSAL_METHOD } from '@/dicts/scm'
import { dictOptions, dictLabel } from '@/dicts/common'

export default {
  name: 'InvSlowTab',
  components: { PtTable, PtStatusTag },
  data() {
    return {
      slowStatusDict: SLOW_STATUS,
      respDict: SLOW_RESPONSIBILITY,
      methodDict: DISPOSAL_METHOD,
      respOptions: dictOptions(SLOW_RESPONSIBILITY),
      methodOptions: dictOptions(DISPOSAL_METHOD),
      slowColumns: [
        { prop: 'id', label: 'ID', width: 60 },
        { prop: 'materialId', label: '物料', width: 90 },
        { prop: 'qty', label: '数量', width: 90, type: 'num' },
        { prop: 'ageDays', label: '库龄', width: 80, type: 'num' },
        { prop: 'responsibility', label: '责任(E-38)', width: 140 },
        { prop: 'status', label: '状态', width: 120 }
      ],
      disposalColumns: [
        { prop: 'id', label: 'ID', width: 60 },
        { prop: 'disposalNo', label: '处置单号', width: 150 },
        { prop: 'slowMovingId', label: '呆滞ID', width: 80 },
        { prop: 'method', label: '处置方式', width: 110 },
        { prop: 'qty', label: '数量', width: 90, type: 'num' },
        { prop: 'expectAmount', label: '预计金额(元)', type: 'money', align: 'right' },
        { prop: 'actualAmount', label: '实际金额(元)', type: 'money', align: 'right' },
        { prop: 'approvalLevel', label: '审批级', width: 90 },
        { prop: 'status', label: '状态', width: 96 }
      ],
      slowList: [], slowLoading: false, slowDialog: false,
      slowPage: { pageNum: 1, pageSize: 20 },
      slowForm: { responsibility: 'DESIGN' }, disposeDialog: false, disposeForm: {}, disposeRow: null,
      materials: [],
      slowRules: {
        materialId: [{ required: true, message: '请选择物料', trigger: 'change' }],
        qty: [{ required: true, message: '请输入数量', trigger: 'blur' }]
      },
      // SPRINT-UID-R15：处置单台账
      disposalList: [], disposalLoading: false,
      disposalPage: { pageNum: 1, pageSize: 20 }
    }
  },
  computed: {
    // 全量数组客户端切片（模式=CountTab）：无值区间返回空数组，由 pager 展示
    pagedSlow() {
      const s = (this.slowPage.pageNum - 1) * this.slowPage.pageSize
      return this.slowList.slice(s, s + this.slowPage.pageSize)
    },
    pagedDisposals() {
      const s = (this.disposalPage.pageNum - 1) * this.disposalPage.pageSize
      return this.disposalList.slice(s, s + this.disposalPage.pageSize)
    }
  },
  mounted() {
    this.loadSlow()
    this.loadDisposals()
  },
  methods: {
    // dictLabel 挂实例（Vue2 模板不解析模块作用域导入——cell-responsibility/cell-method 插槽内使用）
    dictLabel,
    onSlowPage(p) { this.slowPage = { pageNum: p.pageNum, pageSize: p.pageSize } },
    onDisposalPage(p) { this.disposalPage = { pageNum: p.pageNum, pageSize: p.pageSize } },
    /** SPRINT-UID-R15：处置单审批（L1/L2/L3 分级） */
    loadDisposals() {
      this.disposalLoading = true
      http.get('/inv/slow-moving/disposals').then(body => { this.disposalList = body.data || [] })
        .catch(showError).finally(() => { this.disposalLoading = false })
    },
    approveDisposal(row) {
      this.$prompt('审批级别（L1 主管 / L2 部门 / L3 总经理，按金额分级 A-31）', `审批处置单 ${row.disposalNo}`, {
        inputPattern: /^L[123]$/, inputErrorMessage: '请输入 L1 / L2 / L3',
        confirmButtonText: '通过', cancelButtonText: '取消'
      }).then(({ value }) => {
        http.post(`/inv/slow-moving/disposals/${row.id}/approve`, { level: value }).then(() => {
          this.$message.success(`已按 ${value} 级审批通过`)
          this.loadDisposals()
        }).catch(showError)
      }).catch(() => {})
    },
    completeDisposal(row) {
      this.$prompt('实际处置金额（回填，元）', `完成处置单 ${row.disposalNo}`, {
        inputPattern: /^\d+(\.\d{1,2})?$/, inputErrorMessage: '请输入金额（最多两位小数）',
        confirmButtonText: '完成', cancelButtonText: '取消'
      }).then(({ value }) => {
        http.post(`/inv/slow-moving/disposals/${row.id}/complete`, { actualAmount: value }).then(() => {
          this.$message.success('处置已完成（呆滞台账置 DISPOSED）')
          this.loadDisposals()
          this.loadSlow()
        }).catch(showError)
      }).catch(() => {})
    },
    loadSlow() {
      this.slowLoading = true
      http.get('/inv/slow-moving').then(body => {
        this.slowList = body.data || []
      }).catch(showError).finally(() => { this.slowLoading = false })
    },
    /** M4 ID 清零：登记弹窗打开时懒加载物料主数据 */
    openSlow() {
      this.slowDialog = true
      if (!this.materials.length) {
        http.get('/mdm/materials', { params: { pageNum: 1, pageSize: 100 } }).then(body => {
          this.materials = (body.data && body.data.records) || []
        }).catch(() => {})
      }
    },
    registerSlow() {
      this.$refs.slowFormBox.validate(valid => {
        if (!valid) return
        http.post('/inv/slow-moving', this.slowForm).then(() => {
          this.$message.success('呆滞已登记（CANDIDATE）')
          this.slowDialog = false
          this.loadSlow()
        }).catch(showError)
      })
    },
    confirmSlow(row) {
      // E-38 归因在建档时落库，确认仅做状态推进（无归因服务端 422+INV-NO-RESPONSIBILITY）
      http.post(`/inv/slow-moving/${row.id}/confirm`).then(() => {
        this.$message.success('呆滞已确认')
        this.loadSlow()
      }).catch(showError)
    },
    dispose(row) {
      this.disposeRow = row
      this.disposeForm = { method: 'SELL', qty: row.qty }
      this.disposeDialog = true
    },
    createDisposal() {
      http.post(`/inv/slow-moving/${this.disposeRow.id}/disposals`, this.disposeForm).then(body => {
        const d = body.data || {}
        this.$message.success('处置单 ' + d.disposalNo + '（' + d.approvalLevel + '）已发起，待审批')
        this.disposeDialog = false
        this.loadSlow()
      }).catch(showError)
    }
  }
}
</script>

<style scoped>
.inv-sub { margin: 16px 0 8px; font-size: 14px; color: var(--ink); }
.inv-act { color: var(--pri-500, #1F7B8C); font-weight: 600; }
.inv-act:hover { color: var(--pri-700, #155E6C); }
</style>
