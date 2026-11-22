<template>
  <div>
    <div class="pl-toolbar">
      <el-button v-permission="'inv:replenish:create'" size="small" type="primary" icon="el-icon-plus" @click="rpDialog = true">补货申请</el-button>
      <el-select v-model="rpStatus" size="small" style="width:140px" @change="loadReplenish">
        <el-option value="" label="全部状态" />
        <el-option v-for="s in statusOptions" :key="s.value" :value="s.value" :label="s.label" />
      </el-select>
      <el-button size="small" icon="el-icon-refresh" @click="loadReplenish">刷新</el-button>
    </div>
    <el-table :data="rpList" v-loading="rpLoading" size="small" border>
      <el-table-column prop="id" label="ID" width="60" />
      <el-table-column prop="replenishNo" label="补货单号" width="150" />
      <el-table-column prop="mdProjectId" label="项目ID" width="90" />
      <el-table-column prop="urgency" label="紧急度" width="90">
        <template slot-scope="{ row }">
          <!-- B1：紧急度字典（URGENT/HIGH/NORMAL） -->
          <pt-status-tag :value="row.urgency" :dict="urgencyDict" />
        </template>
      </el-table-column>
      <el-table-column prop="reason" label="原因" min-width="160" show-overflow-tooltip />
      <el-table-column prop="amount" label="金额" width="100" align="right" />
      <el-table-column prop="status" label="状态" width="110">
        <template slot-scope="{ row }">
          <!-- B1：补货状态权威值 PENDING/APPROVED/ISSUED/BACKFILLED/LOCKED（ReplenishService） -->
          <pt-status-tag :value="row.status" :dict="rpStatusDict" />
        </template>
      </el-table-column>
      <el-table-column label="操作" width="180" fixed="right">
        <template slot-scope="{ row }">
          <el-button v-if="row.status === 'PENDING'" size="mini" type="text" class="inv-act"
                     v-permission="'inv:replenish:approve'" @click="approveReplenish(row)">审批</el-button>
          <el-button v-if="row.status === 'APPROVED'" size="mini" type="text" class="inv-act"
                     v-permission="'inv:scan'" @click="issueReplenish(row)">发料</el-button>
          <el-button v-if="row.status === 'ISSUED'" size="mini" type="text" class="inv-act"
                     v-permission="'inv:replenish:create'" @click="backfillReplenish(row)">回填</el-button>
          <span v-if="row.status === 'BACKFILLED' || row.status === 'LOCKED'" class="pl-empty-val">—</span>
        </template>
      </el-table-column>
    </el-table>
    <p class="muted">BR-05：发料后 25h 内未回填将由 job 锁定（lock-overdue）；审批→发料→回填全链留痕。</p>

    <!-- 补货申请弹窗 -->
    <el-dialog title="补货申请（BR-05）" :visible.sync="rpDialog" width="560px">
      <el-form label-width="100px" size="small">
        <el-form-item label="项目ID" required><el-input v-model.trim="rpForm.mdProjectId" style="width: 200px" /></el-form-item>
        <el-form-item label="紧急度">
          <el-select v-model="rpForm.urgency" style="width: 200px">
            <el-option value="NORMAL" label="NORMAL 普通" /><el-option value="HIGH" label="HIGH 高" /><el-option value="URGENT" label="URGENT 紧急" />
          </el-select>
        </el-form-item>
        <el-form-item label="原因" required><el-input v-model="rpForm.reason" /></el-form-item>
        <el-form-item label="金额(元)"><el-input-number v-model="rpForm.amount" :min="0" style="width: 200px" /></el-form-item>
        <el-form-item label="明细行">
          <div v-for="(line, idx) in rpForm.lines" :key="idx" style="display:flex;gap:8px;margin-bottom:6px">
            <el-input v-model.trim="line.materialId" placeholder="物料ID" style="width: 120px" />
            <el-input-number v-model="line.qty" :min="1" placeholder="数量" style="width: 130px" />
            <el-input v-model.trim="line.useLocation" placeholder="使用地点" style="flex:1" />
            <el-button size="mini" type="text" class="inv-act" @click="rpForm.lines.splice(idx, 1)">删除</el-button>
          </div>
          <el-button size="small" icon="el-icon-plus" @click="rpForm.lines.push({ materialId: '', qty: 1, useLocation: '' })">加一行</el-button>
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
import http from '@/api/request'
import { showError } from '@/api/request'
import { PtStatusTag } from '@/components/pt'
// B1：状态字典单一来源（ReplenishService 权威值）
import { REPLENISH_STATUS } from '@/dicts/scm'
import { URGENCY, dictOptions } from '@/dicts/common'

export default {
  name: 'InvReplenishTab',
  components: { PtStatusTag },
  data() {
    return {
      rpStatusDict: REPLENISH_STATUS,
      urgencyDict: URGENCY,
      statusOptions: dictOptions(REPLENISH_STATUS),
      rpList: [], rpLoading: false, rpStatus: '', rpDialog: false,
      rpForm: { urgency: 'NORMAL', lines: [{ materialId: '', qty: 1, useLocation: '' }] }
    }
  },
  mounted() {
    this.loadReplenish()
  },
  methods: {
    /** SPRINT-UID-R15：补货全链（BR-05）：申请→审批→发料→回填 */
    loadReplenish() {
      this.rpLoading = true
      http.get('/inv/replenish', { params: { pageNum: 1, pageSize: 50, status: this.rpStatus || undefined } })
        .then(body => { this.rpList = (body.data && body.data.records) || [] })
        .catch(showError).finally(() => { this.rpLoading = false })
    },
    createReplenish() {
      if (!this.rpForm.mdProjectId || !this.rpForm.reason) {
        this.$message.warning('项目ID与原因必填')
        return
      }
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
        this.rpForm = { urgency: 'NORMAL', lines: [{ materialId: '', qty: 1, useLocation: '' }] }
        this.loadReplenish()
      }).catch(showError)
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
