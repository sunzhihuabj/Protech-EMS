<template>
  <div>
    <div class="pl-toolbar">
      <el-button v-permission="'eng:dispatch'" size="small" type="primary" icon="el-icon-plus" @click="dpDialog = true">新建派工（BR-03/04）</el-button>
      <el-button size="small" icon="el-icon-refresh" @click="loadDispatch">刷新</el-button>
    </div>
    <pt-table :columns="dpCols" :data="dispatchList" :loading="dpLoading"
              :total="dispatchTotal" aria-label="派工单台账" empty-type="no-data"
              empty-label="派工单" empty-action-text="新建派工" @empty-action="dpDialog = true">
      <template slot="cell-status" slot-scope="{ row }">
        <pt-status-tag :value="row.status" :dict="'TO_DISPATCH:待下发,DISPATCHED:已下发,DOING:进行中,TO_ACCEPT:待验收,DONE:已完工'" />
      </template>
      <template slot="actions" slot-scope="{ row }">
        <el-button v-for="a in nextActions(row.status)" :key="a" v-permission="'eng:dispatch'" size="mini" type="text" @click.stop="advance(row, a)">{{ actionLabel(a) }}</el-button>
      </template>
    </pt-table>

    <!-- 派工弹窗（SPRINT-A：项目→风场/机组、班组→负责人 联动选择器，替代手输 id） -->
    <el-dialog :close-on-click-modal="false" title="新建派工（缺项目 BR-03 / 缺风场 BR-04）" :visible.sync="dpDialog" width="560px">
      <el-form label-width="100px" size="small">
        <el-form-item label="项目" required>
          <el-select v-model="dpForm.mdProjectId" filterable remote clearable
                     :remote-method="searchProjects" :loading="projectSearching"
                     placeholder="搜索项目名称/编码" style="width: 100%" @change="onDpProjectChange" @clear="clearDpProject">
            <el-option v-for="p in projectOptions" :key="p.id" :value="p.id"
                       :label="p.projectCode + ' ' + (p.stdName || p.projectName || '')" />
          </el-select>
        </el-form-item>
        <el-form-item label="风场" required>
          <el-select v-model="dpForm.farmId" filterable placeholder="选择风场（BR-04）" style="width: 100%">
            <el-option v-for="f in farms" :key="f.id" :value="f.id" :label="f.farmName + '（' + f.farmCode + '）'" />
          </el-select>
        </el-form-item>
        <el-form-item label="机组（多选）">
          <el-select v-model="dpUnitIds" multiple collapse-tags placeholder="选定项目后联动可选机组" style="width: 100%"
                     :disabled="!dpForm.mdProjectId">
            <el-option v-for="u in dispatchUnits" :key="u.id" :value="u.id"
                       :label="u.unitNo + ' ' + (u.unitName || '')" />
          </el-select>
        </el-form-item>
        <el-form-item label="班组" required>
          <el-select v-model="dpForm.crewId" placeholder="选择班组" style="width: 100%" @change="onDpCrewChange">
            <el-option v-for="c in crews" :key="c.id" :value="c.id" :label="c.crewName + '（' + c.crewCode + '）'" />
          </el-select>
        </el-form-item>
        <el-form-item label="负责人" required>
          <el-select v-model="dpForm.leaderId" filterable placeholder="选定班组后联动在册人员" style="width: 100%"
                     :disabled="!dpForm.crewId">
            <el-option v-for="w in dispatchWorkers" :key="w.id" :value="w.id"
                       :label="w.name + (w.status === 'ACTIVE' ? '' : '（' + dictLabel(WORKER_STATUS, w.status) + '）')" />
          </el-select>
        </el-form-item>
        <el-form-item label="计划开始" required><el-date-picker v-model="dpForm.planStart" type="date" value-format="yyyy-MM-dd" style="width: 100%" /></el-form-item>
        <el-form-item label="计划结束" required><el-date-picker v-model="dpForm.planEnd" type="date" value-format="yyyy-MM-dd" style="width: 100%" /></el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="dpDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="createDispatch">创建</el-button>
      </div>
    </el-dialog>
  </div>
</template>

<script>
import http from '@/api/request'
import { WORKER_STATUS } from '@/dicts/eng'
import { dictLabel } from '@/dicts/common'
import { showError } from '@/api/request'
import { PtTable, PtStatusTag } from '@/components/pt'

export default {
  name: 'EngDispatchTab',
  components: { PtTable, PtStatusTag },
  data() {
    return {
      // Vue2 模板不解析模块导入：模板用到的字典常量/函数必须挂 data/methods（否则弹窗一打开就渲染报错）
      WORKER_STATUS,
      dispatchTotal: 0,
      dpCols: [
        { prop: 'dispatchNo', label: '派工单', width: 150 },
        { prop: 'mdProjectId', label: '项目', width: 80 },
        { prop: 'farmId', label: '风场', width: 80 },
        { prop: 'leaderId', label: '负责人', width: 80 },
        { prop: 'planStart', label: '计划开始', width: 112 },
        { prop: 'planEnd', label: '计划结束', width: 112 },
        { prop: 'status', label: '状态', width: 120 }
      ],
      dispatchList: [], dpLoading: false, dpDialog: false, dpForm: {},
      // SPRINT-A：派工联动选择器
      projectOptions: [], projectSearching: false,
      farms: [], crews: [], dispatchUnits: [], dispatchWorkers: [], dpUnitIds: []
    }
  },
  mounted() {
    this.loadDispatch()
    this.loadFarms()
    this.loadCrews()
  },
  methods: {
    dictLabel,
    nextActions(status) {
      // 对齐后端 E-32：TO_DISPATCH→DISPATCHED→DOING→TO_ACCEPT→DONE
      return {
        TO_DISPATCH: ['send'], DISPATCHED: ['start'], DOING: ['accept'], TO_ACCEPT: ['close']
      }[status] || []
    },
    actionLabel(a) {
      return { send: '下发', start: '开工', accept: '提请验收', close: '完工' }[a] || a
    },
    loadDispatch() {
      this.dpLoading = true
      http.get('/eng/dispatch', { params: { pageNum: 1, pageSize: 20 } })
        .then(body => { this.dispatchList = body.data.records || []; this.dispatchTotal = body.data.total || 0 })
        .catch(showError).finally(() => { this.dpLoading = false })
    },
    createDispatch() {
      if (!this.dpForm.mdProjectId || !this.dpForm.farmId || !this.dpForm.crewId || !this.dpForm.leaderId) {
        this.$message.warning('项目/风场/班组/负责人必选（BR-03/04）')
        return
      }
      const payload = { ...this.dpForm, unitIds: this.dpUnitIds.join(',') || null }
      http.post('/eng/dispatch', payload).then(body => {
        this.$message.success('派工单已创建 ' + (body.data.dispatchNo || body.data))
        this.dpDialog = false
        this.dpForm = {}
        this.dpUnitIds = []
        this.loadDispatch()
      }).catch(showError)
    },
    advance(row, action) {
      http.post(`/eng/dispatch/${row.id}/${action}`).then(() => {
        this.$message.success('已' + this.actionLabel(action))
        this.loadDispatch()
      }).catch(showError)
    },
    /* ---------- SPRINT-A：派工联动选择器 ---------- */
    searchProjects(keyword) {
      if (!keyword || keyword.length < 2) { this.projectOptions = []; return }
      this.projectSearching = true
      http.get('/mdm/projects', { params: { pageNum: 1, pageSize: 20, keyword } }).then(body => {
        this.projectOptions = (body.data && body.data.records) || []
      }).catch(() => {}).finally(() => { this.projectSearching = false })
    },
    loadFarms() {
      http.get('/mdm/farms', { params: { status: 'ACTIVE' } }).then(body => {
        this.farms = body.data || []
      }).catch(() => {})
    },
    loadCrews() {
      http.get('/eng/crews').then(body => {
        this.crews = body.data || []
      }).catch(() => {})
    },
    onDpProjectChange() {
      this.dpUnitIds = []
      this.dispatchUnits = []
      if (this.dpForm.mdProjectId) {
        http.get('/eng/units', { params: { projectId: this.dpForm.mdProjectId } }).then(body => {
          this.dispatchUnits = body.data || []
        }).catch(() => {})
      }
    },
    clearDpProject() {
      this.dpUnitIds = []
      this.dispatchUnits = []
    },
    onDpCrewChange() {
      this.dpForm.leaderId = null
      this.dispatchWorkers = []
      if (this.dpForm.crewId) {
        http.get('/eng/workers', { params: { pageNum: 1, pageSize: 100, crewId: this.dpForm.crewId, status: 'ACTIVE' } }).then(body => {
          this.dispatchWorkers = (body.data && body.data.records) || []
        }).catch(() => {})
      }
    }
  }
}
</script>
