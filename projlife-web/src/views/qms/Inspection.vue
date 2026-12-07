<template>
  <!-- 检验台账（FR-QMS-02~07）：列表 + 状态 Tag + 操作 -->
  <div class="pl-page">
    <el-card shadow="never" :body-style="{ padding: '16px' }">
      <div class="pl-toolbar">
        <el-select v-model="query.inspectionType" size="small" style="width: 130px" clearable placeholder="类型" @change="load">
          <el-option value="IQC" label="IQC 来料" /><el-option value="IPQC" label="IPQC 制程" />
          <el-option value="OQC" label="OQC 出货" /><el-option value="FQC" label="FQC 成品" />
        </el-select>
        <el-button size="small" type="primary" icon="el-icon-search" @click="load">查询</el-button>
        <div class="spacer"></div>
        <el-button v-permission="'qms:inspect'" size="small" type="primary" icon="el-icon-plus" @click="dialog = true">新建检验</el-button>
      </div>

      <div v-if="selectedRows.length" class="pl-batch-bar">
        已选 <b>{{ selectedRows.length }}</b> 条
        <span v-if="selectedRows.length > 50" class="danger-ink">（超 50 条建议导出处理）</span>
        <el-button size="mini" type="primary" icon="el-icon-s-check" v-permission="'qms:inspect'" @click="batchCorrect">批量录入结论</el-button>
      </div>
      <pt-table :columns="columns" :data="records" :loading="loading" :total="total"
                :page.sync="page" aria-label="检验台账" empty-type="no-data"
                empty-label="检验单" empty-action-text="新建检验" @empty-action="dialog = true"
          selectable
          @selection-change="rows => selectedRows = rows">
        <template slot="cell-inspectionType" slot-scope="{ row }">
          <pt-status-tag :value="row.inspectionType" :dict="'IQC:IQC 来料,IPQC:IPQC 制程,OQC:OQC 出货,FQC:FQC 成品'" />
        </template>
        <template slot="cell-result" slot-scope="{ row }">
          <pt-status-tag :value="row.result || 'PENDING'"
                         :dict="'PASS:合格,FAIL:不合格,PENDING:待检,CONCESSION:让步'" />
        </template>
        <template slot="cell-humanCorrected" slot-scope="{ row }">
          <span v-if="row.humanCorrected === 1" class="corrected">人工改判</span>
          <span v-else class="muted">AI/原始</span>
        </template>
        <template slot="actions" slot-scope="{ row }">
          <el-button v-if="row.result && row.result !== 'PENDING'" v-permission="'qms:inspect'"
                     size="mini" type="text" @click="openCorrect(row)">纠正</el-button>
        </template>
      </pt-table>
    </el-card>

    <!-- 纠正登记（FR AI 改判留痕：置 human_corrected=1，联动 MES 工序放行） -->
    <el-dialog :close-on-click-modal="false" title="检验纠正登记（人工改判留痕）" :visible.sync="correctDialog" width="440px">
      <div v-if="correctTarget" class="muted" style="margin-bottom: 10px">
        {{ correctTarget.inspectionNo }} · 当前结论：{{ dictLabel(QMS_RESULT, correctTarget.result || 'PENDING') }}
      </div>
      <el-form label-width="90px" size="small">
        <el-form-item label="新结论" required>
          <el-select v-model="correctForm.result" style="width: 100%">
            <el-option value="PASS" label="合格 PASS" />
            <el-option value="FAIL" label="不合格 FAIL" />
            <el-option value="CONCESSION" label="让步接收 CONCESSION" />
          </el-select>
        </el-form-item>
        <el-form-item label="改判理由" required>
          <el-input v-model="correctForm.remark" type="textarea" :rows="3" placeholder="改判依据（留痕，来源为工序的检验将联动 MES 放行/退回）" />
        </el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="correctDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="doCorrect">提交改判</el-button>
      </div>
    </el-dialog>

    <el-dialog :close-on-click-modal="false" title="新建检验单" :visible.sync="dialog" width="480px">
      <el-form label-width="70px" size="small">
        <el-form-item label="类型" required>
          <el-select v-model="form.inspectionType" style="width: 100%">
            <el-option value="IQC" label="IQC 来料" /><el-option value="IPQC" label="IPQC 制程" />
            <el-option value="OQC" label="OQC 出货" /><el-option value="FQC" label="FQC 成品" />
          </el-select>
        </el-form-item>
        <el-form-item label="来源类型"><el-input v-model.trim="form.sourceType" placeholder="MO/PO/..." /></el-form-item>
        <el-form-item label="来源ID"><el-input v-model.trim="form.sourceId" /></el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="dialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="create">创建</el-button>
      </div>
    </el-dialog>
    <el-dialog :close-on-click-modal="false" title="批量录入结论" :visible.sync="batchDialog" width="460px">
      <el-form label-width="90px" size="small">
        <el-form-item label="新结论" required>
          <el-select v-model="batchCorrectForm.result" style="width: 100%">
            <el-option value="PASS" label="合格 PASS" /><el-option value="FAIL" label="不合格 FAIL" />
          </el-select>
        </el-form-item>
        <el-form-item label="备注（留痕）"><el-input v-model="batchCorrectForm.remark" type="textarea" :rows="2" placeholder="批量录入结论留痕；PROCESS 来源将联动 MES 放行/退回" /></el-form-item>
      </el-form>
      <span slot="footer">
        <el-button size="small" @click="batchDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="submitBatchCorrect">确认录入（{{ selectedRows.length }} 条）</el-button>
      </span>
    </el-dialog>

  </div>
</template>

<script>
import { PtTable, PtStatusTag } from '@/components/pt'
import { QMS_RESULT, dictLabel } from '@/dicts/common'
import http, { showError } from '@/api/request'

export default {
  name: 'QmsInspection',
  components: { PtTable, PtStatusTag },
  data() {
    return {
      // Vue2 模板不解析模块导入：模板用到的字典常量/函数必须挂 data/methods（否则纠正弹窗一打开就渲染报错）
      QMS_RESULT,
      columns: [
        { prop: 'inspectionNo', label: '检验单号', width: 170 },
        { prop: 'inspectionType', label: '类型', width: 120 },
        { prop: 'sourceType', label: '来源', width: 90 },
        { prop: 'sourceId', label: '来源ID', width: 90 },
        { prop: 'result', label: '结果', width: 110 },
        { prop: 'humanCorrected', label: '结论来源', width: 100 },
        { prop: 'inspectorId', label: '检验员', width: 90 },
        { prop: 'inspectionTime', label: '检验时间', width: 160 }
      ],
      query: { pageNum: 1, pageSize: 20, inspectionType: '' },
      page: { pageNum: 1, pageSize: 20 },
      records: [], total: 0, loading: false,
      dialog: false, form: {},
      correctDialog: false, correctTarget: null, correctForm: { result: '', remark: '' }
    }
  },
  mounted() { this.load() },
  methods: {
    dictLabel,
    load() {
      this.loading = true
      this.query.pageNum = this.page.pageNum
      this.query.pageSize = this.page.pageSize
      http.get('/qms/inspections', { params: this.query }).then(body => {
        this.records = body.data.records || []
        this.total = body.data.total || 0
      }).catch(showError).finally(() => { this.loading = false })
    },
    create() {
      http.post('/qms/inspections', this.form).then(body => {
        this.$message.success('检验单已创建 ' + body.data)
        this.dialog = false
        this.load()
      }).catch(showError)
    },
    batchCorrect() {
      // R22 P1-3.2：批量录入结论（复用 /correct 单条接口循环；PROCESS 来源联动 MES 放行语义不变）
      const rows = this.selectedRows
      if (!rows.length) return
      if (rows.length > 50) {
        this.$message.warning('超过 50 条，请导出后分批处理')
        return
      }
      this.batchCorrectForm = { result: 'PASS', remark: '批量录入结论' }
      this.batchDialog = true
    },
    submitBatchCorrect() {
      const rows = this.selectedRows
      const form = { result: this.batchCorrectForm.result, remark: this.batchCorrectForm.remark }
      let okCount = 0
      const errs = []
      const chain = rows.reduce((p, row) => p.then(() =>
        http.post(`/qms/inspections/${row.id}/correct`, form)
          .then(() => { okCount++ })
          .catch(e => errs.push((row.inspectionNo || row.id) + '：' + ((e.response && e.response.data && e.response.data.message) || '失败')))
      ), Promise.resolve())
      chain.then(() => {
        this.batchDialog = false
        this.$message.success(`批量录入完成：成功 ${okCount}/${rows.length}` + (errs.length ? '，失败 ' + errs.length + ' 条' : ''))
        if (errs.length) this.$alert(errs.join('<br>'), '失败明细', { dangerouslyUseHTMLString: true })
        this.selectedRows = []
        this.load()
      })
    },
    openCorrect(row) {
      this.correctTarget = row
      this.correctForm = { result: row.result === 'PASS' ? 'FAIL' : 'PASS', remark: '' }
      this.correctDialog = true
    },
    doCorrect() {
      if (!this.correctForm.result || !this.correctForm.remark) {
        this.$message.warning('新结论与改判理由均必填（人工改判留痕）')
        return
      }
      http.post(`/qms/inspections/${this.correctTarget.id}/correct`, this.correctForm)
        .then(() => {
          this.$message.success('改判已留痕（human_corrected=1）')
          this.correctDialog = false
          this.load()
        }).catch(showError)
    }
  }
}
</script>

<style scoped>
.muted { color: var(--ink-3); font-size: 12px; }
.corrected { color: var(--warn); font-size: 12px; }
</style>
