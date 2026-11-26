<template>
  <div>
    <div class="pl-toolbar">
      <el-button v-permission="'eng:after:manage'" size="small" type="primary" icon="el-icon-bell" @click="woDialog = true">报修登记</el-button>
      <el-button size="small" icon="el-icon-refresh" @click="loadWo">刷新</el-button>
    </div>
    <pt-table :columns="woCols" :data="woList" :loading="woLoading"
              :total="(woList || []).length" aria-label="售后工单台账" empty-type="no-data"
              empty-label="售后工单" empty-action-text="报修登记" @empty-action="woDialog = true">
      <template slot="cell-urgency" slot-scope="{ row }">
        <pt-status-tag :value="row.urgency" :dict="'HIGH:高,NORMAL:中,LOW:低'" />
      </template>
      <template slot="cell-warrantyFlag" slot-scope="{ row }">{{ row.warrantyFlag === 1 ? '是' : '否' }}</template>
      <template slot="actions" slot-scope="{ row }">
        <el-button v-if="row.status === 'TO_DISPATCH'" v-permission="'eng:after:manage'" size="mini" type="text" @click.stop="respondWo(row)">响应</el-button>
        <el-button v-if="row.status === 'RESPONDED'" v-permission="'eng:after:manage'" size="mini" type="text" @click.stop="closeWo(row)">闭环</el-button>
      </template>
    </pt-table>

    <!-- 报修弹窗 -->
    <el-dialog :close-on-click-modal="false" title="售后报修（WO 编号自动生成）" :visible.sync="woDialog" width="460px">
      <el-form label-width="100px" size="small">
        <el-form-item label="项目ID" required><el-input v-model.trim="woForm.mdProjectId" /></el-form-item>
        <el-form-item label="故障类型"><el-input v-model.trim="woForm.faultType" placeholder="PITCH_FAULT/YAW_FAULT/..." /></el-form-item>
        <el-form-item label="紧急度">
          <el-select v-model="woForm.urgency" style="width: 100%">
            <el-option value="HIGH" label="高" /><el-option value="NORMAL" label="中" /><el-option value="LOW" label="低" />
          </el-select>
        </el-form-item>
        <el-form-item label="保内">
          <el-switch v-model="woForm.warrantyFlag" :active-value="1" :inactive-value="0" />
        </el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="woDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="createWo">登记</el-button>
      </div>
    </el-dialog>
  </div>
</template>

<script>
import http from '@/api/request'
import { showError } from '@/api/request'
import { PtTable, PtStatusTag } from '@/components/pt'

export default {
  name: 'EngAfterTab',
  components: { PtTable, PtStatusTag },
  data() {
    return {
      woCols: [
        { prop: 'orderNo', label: '工单号', width: 160 },
        { prop: 'faultType', label: '故障类型', width: 130 },
        { prop: 'urgency', label: '紧急度', width: 90 },
        { prop: 'warrantyFlag', label: '保内', width: 70 },
        { prop: 'status', label: '状态', width: 120 },
        { prop: 'solution', label: '方案', minWidth: 180 }
      ],
      woList: [], woLoading: false, woDialog: false, woForm: { urgency: 'NORMAL', warrantyFlag: 0 }
    }
  },
  mounted() {
    this.loadWo()
  },
  methods: {
    loadWo() {
      this.woLoading = true
      http.get('/eng/records/after-sales').then(body => {
        this.woList = body.data || []
      }).catch(showError).finally(() => { this.woLoading = false })
    },
    createWo() {
      http.post('/eng/records/after-sales', this.woForm).then(body => {
        this.$message.success('工单 ' + body.data.orderNo + ' 已登记')
        this.woDialog = false
        this.loadWo()
      }).catch(showError)
    },
    respondWo(row) {
      http.post(`/eng/records/after-sales/${row.id}/respond`, {}).then(() => {
        this.$message.success('已响应')
        this.loadWo()
      }).catch(showError)
    },
    closeWo(row) {
      this.$prompt('处理方案（≥5 字），格式：方案,费用', '售后闭环', { inputValue: '更换部件并测试通过,3200' })
        .then(({ value }) => {
          const [solution, costAmount] = value.split(',').map(s => s.trim())
          return http.post(`/eng/records/after-sales/${row.id}/close`, { solution, costAmount })
        })
        .then(() => { this.$message.success('已闭环（客户确认置位）'); this.loadWo() })
        .catch(showError)
    }
  }
}
</script>
