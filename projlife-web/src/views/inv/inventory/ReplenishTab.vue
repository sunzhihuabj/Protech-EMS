<template>
  <div>
    <!-- ①②③④ 四段范式（模式=scm/PurchaseOrder）：el-table→pt-table；
         GET /inv/replenish 后端为 PageReq(pageNum/pageSize)+status 真分页（InventoryController.page→PageResp），
         total 接 body.data.total 真值（R32 教训，原页写死 pageNum=1/pageSize=50）；筛选/刷新入 toolbar slot；
         审批/发料/回填操作与补货申请弹窗原样保留（keep-alive 子组件形态不变，父页 Inventory.vue 包裹） -->
    <pt-table :columns="rpColumns" :data="rpList" :loading="rpLoading" :total="rpTotal"
              :page.sync="rpPage" @page-change="onRpPage"
              aria-label="补货台账" empty-type="no-data" empty-label="补货台账"
              empty-action-text="补货申请" @empty-action="openRp">
      <template slot="toolbar">
        <el-button v-permission="'inv:replenish:create'" size="small" type="primary" icon="el-icon-plus" @click="openRp">补货申请</el-button>
        <el-select v-model="rpStatus" size="small" style="width:140px" @change="onRpFilter">
          <el-option value="" label="全部状态" />
          <el-option v-for="s in statusOptions" :key="s.value" :value="s.value" :label="s.label" />
        </el-select>
        <el-button size="small" icon="el-icon-refresh" @click="loadReplenish">刷新</el-button>
      </template>
      <template slot="cell-urgency" slot-scope="{ row }">
        <!-- B1：紧急度字典（URGENT/HIGH/NORMAL）；字典常量已在 data 挂载（R34/R35-3 教训：Vue2 模板不解析模块作用域导入） -->
        <pt-status-tag :value="row.urgency" :dict="urgencyDict" />
      </template>
      <template slot="cell-status" slot-scope="{ row }">
        <!-- B1：补货状态权威值 PENDING/APPROVED/ISSUED/BACKFILLED/LOCKED（ReplenishService） -->
        <pt-status-tag :value="row.status" :dict="rpStatusDict" />
      </template>
      <template slot="actions" slot-scope="{ row }">
        <el-button v-if="row.status === 'PENDING'" size="mini" type="text" class="inv-act"
                   v-permission="'inv:replenish:approve'" @click.stop="approveReplenish(row)">审批</el-button>
        <el-button v-if="row.status === 'APPROVED'" size="mini" type="text" class="inv-act"
                   v-permission="'inv:scan'" @click.stop="issueReplenish(row)">发料</el-button>
        <el-button v-if="row.status === 'ISSUED'" size="mini" type="text" class="inv-act"
                   v-permission="'inv:replenish:create'" @click.stop="backfillReplenish(row)">回填</el-button>
        <span v-if="row.status === 'BACKFILLED' || row.status === 'LOCKED'" class="pl-empty-val">—</span>
      </template>
    </pt-table>
    <p class="muted">BR-05：发料后 25h 内未回填将由 job 锁定（lock-overdue）；审批→发料→回填全链留痕。</p>

    <!-- 补货申请弹窗（原样保留） -->
    <el-dialog :close-on-click-modal="false" title="补货申请（BR-05）" :visible.sync="rpDialog" width="560px">
      <el-form ref="rpFormBox" :model="rpForm" :rules="rpRules" label-width="100px" size="small">
        <el-form-item label="项目" prop="mdProjectId" required>
          <el-select v-model="rpForm.mdProjectId" filterable style="width: 200px">
            <el-option v-for="p in projects" :key="p.id" :value="p.id" :label="`${p.projectCode} ${p.stdName}`" />
          </el-select>
        </el-form-item>
        <el-form-item label="紧急度">
          <el-select v-model="rpForm.urgency" style="width: 200px">
            <el-option value="NORMAL" label="NORMAL 普通" /><el-option value="HIGH" label="HIGH 高" /><el-option value="URGENT" label="URGENT 紧急" />
          </el-select>
        </el-form-item>
        <el-form-item label="原因" prop="reason" required><el-input v-model="rpForm.reason" /></el-form-item>
        <el-form-item label="金额(元)"><el-input-number v-model="rpForm.amount" :min="0" style="width: 200px" /></el-form-item>
        <el-form-item label="明细行">
          <div v-for="(line, idx) in rpForm.lines" :key="idx" style="display:flex;gap:8px;margin-bottom:6px">
            <el-select v-model="line.materialId" filterable placeholder="物料" style="width: 150px">
              <el-option v-for="m in materials" :key="m.id" :value="m.id" :label="(m.materialCode || '') + ' ' + (m.materialName || '')" />
            </el-select>
            <el-input-number v-model="line.qty" :min="1" placeholder="数量" style="width: 130px" />
            <el-input v-model.trim="line.useLocation" placeholder="使用地点" style="flex:1" />
            <el-button size="mini" type="text" class="inv-act" @click="rpForm.lines.splice(idx, 1)">删除</el-button>
          </div>
          <el-button size="small" icon="el-icon-plus" @click="rpForm.lines.push({ materialId: null, qty: 1, useLocation: '' })">加一行</el-button>
        </el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="rpDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="createReplenish">提交申请</el-button>
      </div>
    </el-dialog>
  </div>
</template>

<script>
import http, { showError } from '@/api/request'
import { PtTable, PtStatusTag } from '@/components/pt'
// B1：状态字典单一来源（ReplenishService 权威值）；字典常量 data 挂载（R34/R35-3 教训）
import { REPLENISH_STATUS } from '@/dicts/scm'
import { URGENCY, dictOptions } from '@/dicts/common'

export default {
  name: 'InvReplenishTab',
  components: { PtTable, PtStatusTag },
  data() {
    return {
      rpStatusDict: REPLENISH_STATUS,
      urgencyDict: URGENCY,
      statusOptions: dictOptions(REPLENISH_STATUS),
      rpColumns: [
        { prop: 'id', label: 'ID', width: 60 },
        { prop: 'replenishNo', label: '补货单号', width: 150 },
        { prop: 'mdProjectId', label: '项目ID', width: 90 },
        { prop: 'urgency', label: '紧急度', width: 90 },
        { prop: 'reason', label: '原因', minWidth: 160 },
        { prop: 'amount', label: '金额(元)', type: 'money', align: 'right' },
        { prop: 'status', label: '状态', width: 110 }
      ],
      rpList: [], rpLoading: false, rpTotal: 0, rpStatus: '', rpDialog: false,
      rpPage: { pageNum: 1, pageSize: 20 },
      rpForm: { urgency: 'NORMAL', lines: [{ materialId: null, qty: 1, useLocation: '' }] },
      projects: [], materials: [],
      rpRules: {
        mdProjectId: [{ required: true, message: '请选择项目', trigger: 'change' }],
        reason: [{ required: true, message: '请输入补货原因', trigger: 'blur' }]
      }
    }
  },
  mounted() {
    this.loadReplenish()
  },
  methods: {
    onRpPage(p) { this.rpPage = { pageNum: p.pageNum, pageSize: p.pageSize }; this.loadReplenish() },
    onRpFilter() { this.rpPage.pageNum = 1; this.loadReplenish() },
    /** SPRINT-UID-R15：补货全链（BR-05）：申请→审批→发料→回填；服务端真分页（PageReq→PageResp） */
    loadReplenish() {
      this.rpLoading = true
      http.get('/inv/replenish', { params: { pageNum: this.rpPage.pageNum, pageSize: this.rpPage.pageSize, status: this.rpStatus || undefined } })
        .then(body => {
          this.rpList = (body.data && body.data.records) || []
          this.rpTotal = (body.data && body.data.total) || 0
        })
        .catch(showError).finally(() => { this.rpLoading = false })
    },
    /** M4 ID 清零：申请弹窗打开时懒加载主数据 */
    openRp() {
      this.rpDialog = true
      if (!this.projects.length) {
        http.get('/mdm/projects', { params: { pageNum: 1, pageSize: 100 } }).then(body => {
          this.projects = (body.data && body.data.records) || []
        }).catch(() => {})
      }
      if (!this.materials.length) {
        http.get('/mdm/materials', { params: { pageNum: 1, pageSize: 100 } }).then(body => {
          this.materials = (body.data && body.data.records) || []
        }).catch(() => {})
      }
    },
    createReplenish() {
      this.$refs.rpFormBox.validate(valid => {
        if (!valid) return
        const lines = (this.rpForm.lines || []).filter(l => l.materialId)
          .map(l => ({ materialId: Number(l.materialId), qty: l.qty, useLocation: l.useLocation || undefined }))
        http.post('/inv/replenish', {
          mdProjectId: Number(this.rpForm.mdProjectId),
          reason: this.rpForm.reason,
          urgency: this.rpForm.urgency,
          amount: this.rpForm.amount || undefined,
          lines
        }).then(body => {
          this.$message.success('补货申请已提交 ' + (body.data || ''))
          this.rpDialog = false
          this.rpForm = { urgency: 'NORMAL', lines: [{ materialId: null, qty: 1, useLocation: '' }] }
          this.loadReplenish()
        }).catch(showError)
      })
    },
    approveReplenish(row) {
      this.$confirm(`审批通过补货单 #${row.id}？通过后可发料。`, '补货审批', {
        type: 'warning', confirmButtonText: '通过', cancelButtonText: '取消'
      }).then(() => {
        http.post(`/inv/replenish/${row.id}/approve`).then(() => {
          this.$message.success('已审批通过')
          this.loadReplenish()
        }).catch(showError)
      }).catch(() => {})
    },
    issueReplenish(row) {
      this.$confirm(`发料补货单 #${row.id}？发料后 25h 内须回填（BR-05）。`, '发料确认', {
        type: 'warning', confirmButtonText: '发料', cancelButtonText: '取消'
      }).then(() => {
        http.post(`/inv/replenish/${row.id}/issue`).then(() => {
          this.$message.success('已发料，请及时回填')
          this.loadReplenish()
        }).catch(showError)
      }).catch(() => {})
    },
    backfillReplenish(row) {
      this.$confirm(`回填补货单 #${row.id} 实际用量？回填后流程闭环。`, '回填确认', {
        type: 'warning', confirmButtonText: '回填', cancelButtonText: '取消'
      }).then(() => {
        http.post(`/inv/replenish/${row.id}/backfill`).then(() => {
          this.$message.success('已回填，补货闭环')
          this.loadReplenish()
        }).catch(showError)
      }).catch(() => {})
    }
  }
}
</script>

<style scoped>
/* 原模板引用 muted/inv-act 但未定义（同目录 SlowTab/CountTab 均本地定义）——补齐令牌取色 */
.muted { color: var(--ink-3); font-size: 12px; }
.inv-act { color: var(--pri-500, #1F7B8C); font-weight: 600; }
.inv-act:hover { color: var(--pri-700, #155E6C); }
</style>
