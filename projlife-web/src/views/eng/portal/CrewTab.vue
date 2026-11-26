<template>
  <div>
    <div class="pl-toolbar">
      <el-button v-permission="'eng:crew:manage'" size="small" type="primary" icon="el-icon-plus" @click="workerDialog = true">建人员档案</el-button>
      <el-select v-model="workerStatus" size="small" style="width: 130px" clearable placeholder="准入状态" @change="loadWorkers">
        <el-option value="PENDING" label="待激活" /><el-option value="ACTIVE" label="已激活" />
        <el-option value="FROZEN" label="已冻结" /><el-option value="EXPIRED" label="授权过期" />
      </el-select>
      <el-button size="small" icon="el-icon-refresh" @click="loadWorkers">刷新</el-button>
    </div>
    <pt-table :columns="workerCols" :data="workers" :loading="workerLoading" :total="workerTotal"
              aria-label="班组人员台账" empty-type="no-data" empty-label="人员"
              empty-action-text="建人员档案" @empty-action="workerDialog = true">
      <template slot="cell-status" slot-scope="{ row }">
        <pt-status-tag :value="row.status || 'PENDING'" :dict="'PENDING:待激活,ACTIVE:已激活,FROZEN:已冻结,EXPIRED:授权过期'" />
      </template>
      <template slot="cell-insuranceExpire" slot-scope="{ row }">
        <span :class="{ 'danger-text': isInsuranceExpired(row) }">{{ row.insuranceExpire || '未登记' }}</span>
      </template>
      <template slot="actions" slot-scope="{ row }">
        <el-button v-if="row.status === 'PENDING'" v-permission="'eng:crew:manage'" size="mini" type="text" @click.stop="activateWorker(row)">激活授权</el-button>
      </template>
    </pt-table>
    <p class="muted" style="margin: 6px 0 0">UC-ENG-10：保险过期激活将被拒绝（FROZEN/EXPIRED 亦不可激活）；身份证 AES 密文在 S9 安全批次接入。</p>

    <!-- 人员档案弹窗（FR-ENG-01/02：W 编号自动取号，PENDING 待激活） -->
    <el-dialog :close-on-click-modal="false" title="建班组人员档案（W 编号自动取号）" :visible.sync="workerDialog" width="480px">
      <el-form label-width="110px" size="small">
        <el-form-item label="姓名" required><el-input v-model.trim="workerForm.name" /></el-form-item>
        <el-form-item label="班组ID" required><el-input-number v-model="workerForm.crewId" :min="1" :controls="false" style="width: 100%" /></el-form-item>
        <el-form-item label="手机号"><el-input v-model.trim="workerForm.phone" /></el-form-item>
        <el-form-item label="保险到期日">
          <el-date-picker v-model="workerForm.insuranceExpire" type="date" value-format="yyyy-MM-dd" style="width: 100%" placeholder="UC-ENG-10 激活前置校验" />
        </el-form-item>
        <el-form-item label="证书(JSON)"><el-input v-model="workerForm.certificatesJson" type="textarea" :rows="2" placeholder='如 [{"type":"电工证","no":"T12345"}]' /></el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="workerDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="createWorker">建档</el-button>
      </div>
    </el-dialog>
  </div>
</template>

<script>
import http from '@/api/request'
import { showError } from '@/api/request'
import { PtTable, PtStatusTag } from '@/components/pt'

export default {
  name: 'EngCrewTab',
  components: { PtTable, PtStatusTag },
  data() {
    return {
      workerTotal: 0,
      workerCols: [
        { prop: 'workerCode', label: '工号', width: 100 },
        { prop: 'name', label: '姓名', width: 100 },
        { prop: 'crewId', label: '班组', width: 70 },
        { prop: 'phone', label: '手机号', width: 130 },
        { prop: 'insuranceExpire', label: '保险到期', width: 110 },
        { prop: 'status', label: '准入状态', width: 100 }
      ],
      workers: [], workerLoading: false, workerStatus: '', workerDialog: false, workerForm: {}
    }
  },
  mounted() {
    this.loadWorkers()
  },
  methods: {
    /* ---------- SPRINT-UID-R20：班组人员准入（FR-ENG-01/02，UC-ENG-10） ---------- */
    isInsuranceExpired(row) {
      return row.insuranceExpire && row.insuranceExpire < new Date().toISOString().slice(0, 10)
    },
    loadWorkers() {
      this.workerLoading = true
      const params = { pageNum: 1, pageSize: 50 }
      if (this.workerStatus) params.status = this.workerStatus
      http.get('/eng/workers', { params }).then(body => {
        this.workers = (body.data && body.data.records) || []
        this.workerTotal = (body.data && body.data.total) || this.workers.length
      }).catch(showError).finally(() => { this.workerLoading = false })
    },
    createWorker() {
      if (!this.workerForm.name || !this.workerForm.crewId) {
        this.$message.warning('姓名与班组必填')
        return
      }
      http.post('/eng/workers', this.workerForm).then(body => {
        this.$message.success('人员已建档 ' + (typeof body.data === 'object' ? body.data.workerCode : body.data) + '（PENDING，待激活）')
        this.workerDialog = false
        this.workerForm = {}
        this.loadWorkers()
      }).catch(showError)
    },
    activateWorker(row) {
      const tip = this.isInsuranceExpired(row)
        ? `保险已于 ${row.insuranceExpire} 过期，激活将被 UC-ENG-10 拒绝`
        : `激活 ${row.name}（${row.workerCode}）的施工授权？`
      this.$confirm(tip, '人员激活授权', { type: this.isInsuranceExpired(row) ? 'warning' : 'info' }).then(() => {
        http.post(`/eng/workers/${row.id}/activate`).then(() => {
          this.$message.success('已激活（ACTIVE，可参与派工）')
          this.loadWorkers()
        }).catch(showError)
      }).catch(() => {})
    }
  }
}
</script>

<style scoped>
.danger-text { color: var(--danger); }
</style>
