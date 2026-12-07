<template>
  <div class="pl-page">
    <el-tabs v-model="tab">
      <!-- 送货单（R44：页签内容区即一张卡 .pl-tab-body，规则在 protech-console.css §7） -->
      <el-tab-pane label="送货单" name="notes">
        <div class="pl-tab-body">
          <div class="pl-toolbar">
            <el-button v-permission="'thd:portal'" size="small" type="primary" icon="el-icon-plus" @click="noteDialog = true">新建送货单（BR-06 无价格）</el-button>
          </div>
          <el-empty description="送货单经 DN 编号登记后打印留痕（printed_at/by），字段不含价格" :image-size="70" />
        </div>
      </el-tab-pane>

      <!-- 人员项目授权 -->
      <el-tab-pane label="人员项目授权" name="grants">
        <div class="pl-tab-body">
        <!-- ① PtFilterBar 筛选（对齐 GET /api/v1/thd/worker-projects：Controller page 实参仅
             status(eq) 可选；keyword 后端不支持，按"不造假"裁决不加）；列表为全量 List，分页前端切片 -->
        <pt-filter-bar :fields="grantFields" :model.sync="grantQuery" collapsed @search="onGrantFilter" @reset="onGrantFilter" />
        <p class="muted">黑名单生效人员将被拦截（THD-BLACKLISTED）；授权到期自动 EXPIRED（job 扫描）；撤销需填原因。</p>
        <!-- ②③④ PtTable：授权进场入口入 toolbar；撤销（prompt 必填原因）保留 -->
        <pt-table :columns="grantColumns" :data="pagedGrants" :loading="grantsLoading" :total="grants.length"
                  :page.sync="grantPage" @page-change="onGrantPage"
                  aria-label="授权列表" empty-type="no-data" empty-label="授权记录"
                  empty-action-text="授权进场" @empty-action="grantDialog = true">
          <template slot="toolbar">
            <el-button v-permission="'thd:portal'" size="small" type="primary" icon="el-icon-key" @click="grantDialog = true">授权进场</el-button>
          </template>
          <template slot="cell-status" slot-scope="{ row }">
            <!-- B1：授权状态权威值 GRANTED/REVOKED/FROZEN（EXPIRED 由 job 置入） -->
            <pt-status-tag :value="row.status" :dict="grantStatusDict" />
          </template>
          <template slot="actions" slot-scope="{ row }">
            <el-button v-if="row.status === 'GRANTED'" size="mini" type="text" class="thd-danger"
                       v-permission="'thd:portal'" @click.stop="revokeGrant(row)">撤销</el-button>
            <span v-else class="pl-empty-val">—</span>
          </template>
        </pt-table>
        </div>
      </el-tab-pane>

      <!-- 考核评价 -->
      <el-tab-pane label="考核评价" name="eval">
        <!-- R44：页签内容区即一张卡（.pl-tab-body + .pl-tab-title，规则在 protech-console.css §7） -->
        <div class="pl-tab-body">
          <div class="pl-tab-title">四维评价（均分定级 A≥90 / B≥75 / C≥60 / D）</div>
          <el-form inline size="small">
            <el-form-item label="对象类型">
              <el-select v-model="evalForm.targetType" style="width: 120px">
                <el-option value="SUPPLIER" label="供应商" /><el-option value="CREW" label="班组" />
              </el-select>
            </el-form-item>
            <el-form-item label="对象ID"><el-input v-model.trim="evalForm.targetId" style="width: 80px" /></el-form-item>
            <el-form-item label="考核期"><el-input v-model.trim="evalForm.period" placeholder="2026-10" style="width: 100px" /></el-form-item>
            <el-form-item label="质量"><el-input v-model.trim="evalForm.qualityScore" style="width: 70px" /></el-form-item>
            <el-form-item label="交付"><el-input v-model.trim="evalForm.deliveryScore" style="width: 70px" /></el-form-item>
            <el-form-item label="安全"><el-input v-model.trim="evalForm.safetyScore" style="width: 70px" /></el-form-item>
            <el-form-item label="服务"><el-input v-model.trim="evalForm.serviceScore" style="width: 70px" /></el-form-item>
            <el-form-item><el-button v-permission="'thd:portal'" size="small" type="primary" @click="evaluate">提交评价</el-button></el-form-item>
          </el-form>
          <el-descriptions v-if="evalResult" :column="3" size="small" border>
            <el-descriptions-item label="均分">{{ evalResult.totalScore }}</el-descriptions-item>
            <el-descriptions-item label="定级">
              <pt-status-tag :value="evalResult.grade" :dict="evalGradeDict" />
            </el-descriptions-item>
            <el-descriptions-item label="口径">同期重复提交视为修正（UK 幂等）</el-descriptions-item>
          </el-descriptions>
        </div>
      </el-tab-pane>

      <!-- 黑名单 -->
      <el-tab-pane label="黑名单" name="blacklist">
        <!-- R44：页签内容区即一张卡（.pl-tab-body，规则在 protech-console.css §7） -->
        <div class="pl-tab-body">
          <div class="pl-tab-title">黑名单管理（原因必填，生效即冻结在场授权）</div>
          <el-form inline size="small">
            <el-form-item label="对象类型">
              <el-select v-model="blForm.targetType" style="width: 120px">
                <el-option value="SUPPLIER" label="供应商" /><el-option value="CREW" label="班组" /><el-option value="WORKER" label="人员" />
              </el-select>
            </el-form-item>
            <el-form-item label="对象ID"><el-input v-model.trim="blForm.targetId" style="width: 80px" /></el-form-item>
            <el-form-item label="原因" required><el-input v-model="blForm.reason" style="width: 240px" /></el-form-item>
            <el-form-item><el-button v-permission="'thd:portal'" size="small" type="danger" @click="blacklistAdd">拉黑</el-button></el-form-item>
          </el-form>
          <p class="muted">解除走 /release（留解除日期）；解除后可重新授权进场。</p>
          <!-- GET /thd/blacklist 无任何查询参数（Controller 无 @RequestParam）→ 不加筛选条（不造假）；分页前端切片 -->
          <pt-table :columns="blColumns" :data="pagedBlacklists" :loading="blLoading" :total="blacklists.length"
                    :page.sync="blPage" @page-change="onBlPage" style="margin-top: 8px"
                    aria-label="黑名单列表" empty-type="no-data" empty-label="黑名单记录">
            <template slot="cell-targetType" slot-scope="{ row }">{{ dictLabel(targetTypeDict, row.targetType) }}</template>
            <template slot="cell-status" slot-scope="{ row }">
              <!-- B1：黑名单状态权威值 ACTIVE/RELEASED（ThdBlacklist） -->
              <pt-status-tag :value="row.status" :dict="blacklistStatusDict" />
            </template>
            <template slot="actions" slot-scope="{ row }">
              <el-button v-if="row.status === 'ACTIVE'" size="mini" type="text" class="thd-danger"
                         v-permission="'thd:portal'" @click.stop="releaseBlacklist(row)">解除</el-button>
              <span v-else class="pl-empty-val">—</span>
            </template>
          </pt-table>
        </div>
      </el-tab-pane>
    </el-tabs>

    <!-- 送货单弹窗 -->
    <el-dialog :close-on-click-modal="false" title="新建送货单" :visible.sync="noteDialog" width="500px">
      <el-form label-width="90px" size="small">
        <el-form-item label="采购订单ID" required><el-input v-model.trim="noteForm.poId" /></el-form-item>
        <el-form-item label="送货日期"><el-date-picker v-model="noteForm.deliveryDate" type="date" value-format="yyyy-MM-dd" style="width: 100%" /></el-form-item>
        <el-form-item label="明细 JSON"><el-input v-model="noteForm.itemsJson" type="textarea" :rows="3" placeholder='[{"material":"M-1","qty":5}]' /></el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="noteDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="createNote">登记并打印</el-button>
      </div>
    </el-dialog>

    <!-- 授权弹窗 -->
    <el-dialog :close-on-click-modal="false" title="人员项目授权" :visible.sync="grantDialog" width="460px">
      <el-form label-width="60px" size="small">
        <el-form-item label="人员ID" required><el-input v-model.trim="grantForm.workerId" /></el-form-item>
        <el-form-item label="项目ID" required><el-input v-model.trim="grantForm.mdProjectId" /></el-form-item>
        <el-form-item label="授权起" required><el-date-picker v-model="grantForm.authStart" type="date" value-format="yyyy-MM-dd" style="width: 100%" /></el-form-item>
        <el-form-item label="授权止" required><el-date-picker v-model="grantForm.authEnd" type="date" value-format="yyyy-MM-dd" style="width: 100%" /></el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="grantDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="grant">授权</el-button>
      </div>
    </el-dialog>
  </div>
</template>

<script>
import http from '@/api/request'
import { showError } from '@/api/request'
import { PtFilterBar, PtTable, PtStatusTag } from '@/components/pt'
// B1：状态字典单一来源（ThdWorkerProject/ThdBlacklist 权威值）
import { THD_GRANT_STATUS, THD_BLACKLIST_STATUS } from '@/dicts/eng'
import { THD_TARGET_TYPE, EVAL_GRADE, dictLabel, dictOptions } from '@/dicts/common'

export default {
  name: 'ThdPortal',
  components: { PtFilterBar, PtTable, PtStatusTag },
  data() {
    return {
      tab: 'notes',
      grantStatusDict: THD_GRANT_STATUS,
      blacklistStatusDict: THD_BLACKLIST_STATUS,
      targetTypeDict: THD_TARGET_TYPE,
      evalGradeDict: EVAL_GRADE,
      grantColumns: [
        { prop: 'id', label: 'ID', width: 60 },
        { prop: 'workerId', label: '人员ID', width: 90 },
        { prop: 'mdProjectId', label: '项目ID', width: 90 },
        { prop: 'authStart', label: '授权起', width: 110 },
        { prop: 'authEnd', label: '授权止', width: 110 },
        { prop: 'status', label: '状态', width: 100 },
        { prop: 'frozenReason', label: '冻结/撤销原因', minWidth: 150 }
      ],
      blColumns: [
        { prop: 'id', label: 'ID', width: 60 },
        { prop: 'targetType', label: '对象类型', width: 100 },
        { prop: 'targetId', label: '对象ID', width: 80 },
        { prop: 'reason', label: '拉黑原因', minWidth: 160 },
        { prop: 'effectiveDate', label: '生效日', width: 110 },
        { prop: 'releaseDate', label: '解除日', width: 110 },
        { prop: 'status', label: '状态', width: 90 }
      ],
      noteDialog: false, noteForm: {},
      grantDialog: false, grantForm: {},
      grants: [], grantsLoading: false,
      // 筛选模型对齐 ThdPortalController.grants(status)；全量 List 返回 → 前端切片分页
      grantQuery: { status: '' },
      grantPage: { pageNum: 1, pageSize: 20 },
      blPage: { pageNum: 1, pageSize: 20 },
      evalForm: { targetType: 'CREW' }, evalResult: null,
      blForm: { targetType: 'WORKER' },
      blacklists: [], blLoading: false
    }
  },
  computed: {
    grantFields() {
      return [{ prop: 'status', label: '状态', type: 'select', options: dictOptions(THD_GRANT_STATUS) }]
    },
    pagedGrants() {
      const s = (this.grantPage.pageNum - 1) * this.grantPage.pageSize
      return this.grants.slice(s, s + this.grantPage.pageSize)
    },
    pagedBlacklists() {
      const s = (this.blPage.pageNum - 1) * this.blPage.pageSize
      return this.blacklists.slice(s, s + this.blPage.pageSize)
    }
  },
  mounted() {
    this.loadGrants()
    this.loadBlacklists()
  },
  watch: {
    tab(val) {
      if (val === 'grants') this.loadGrants()
      if (val === 'blacklist') this.loadBlacklists()
    }
  },
  methods: {
    dictLabel,
    onGrantFilter() { this.grantPage.pageNum = 1; this.loadGrants() },
    onGrantPage(p) { this.grantPage = { pageNum: p.pageNum, pageSize: p.pageSize } },
    onBlPage(p) { this.blPage = { pageNum: p.pageNum, pageSize: p.pageSize } },
    loadGrants() {
      this.grantsLoading = true
      http.get('/thd/worker-projects', { params: { status: this.grantQuery.status || undefined } })
        .then(body => { this.grants = body.data || [] })
        .catch(showError).finally(() => { this.grantsLoading = false })
    },
    loadBlacklists() {
      this.blLoading = true
      http.get('/thd/blacklist').then(body => { this.blacklists = body.data || [] })
        .catch(showError).finally(() => { this.blLoading = false })
    },
    revokeGrant(row) {
      this.$prompt('撤销原因（必填）', '撤销授权 #' + row.id, {
        inputValidator: v => !!(v && v.trim()) || '撤销原因必填',
        confirmButtonText: '撤销', cancelButtonText: '取消'
      }).then(({ value }) => {
        http.post(`/thd/worker-projects/${row.id}/revoke`, { reason: value.trim() }).then(() => {
          this.$message.success('授权已撤销')
          this.loadGrants()
        }).catch(showError)
      }).catch(() => {})
    },
    releaseBlacklist(row) {
      this.$confirm(`解除黑名单 #${row.id}（${row.targetType}/${row.targetId}）？解除后可重新授权进场。`, '解除确认', {
        type: 'warning', confirmButtonText: '解除', cancelButtonText: '取消'
      }).then(() => {
        http.post(`/thd/blacklist/${row.id}/release`).then(() => {
          this.$message.success('黑名单已解除')
          this.loadBlacklists()
          this.loadGrants()
        }).catch(showError)
      }).catch(() => {})
    },
    createNote() {
      http.post('/thd/delivery-notes', this.noteForm).then(body => {
        const note = body.data
        return http.post(`/thd/delivery-notes/${note.id}/print`).then(() => note)
      }).then(note => {
        this.$message.success('送货单 ' + note.noteNo + ' 已登记并打印留痕')
        this.noteDialog = false
      }).catch(showError)
    },
    grant() {
      http.post('/thd/worker-projects', this.grantForm).then(body => {
        this.$message.success('授权 ' + dictLabel(THD_GRANT_STATUS, body.data.status) + ' 已生效')
        this.grantDialog = false
      }).catch(showError)
    },
    evaluate() {
      http.post('/thd/evaluations', this.evalForm).then(body => {
        this.evalResult = body.data
        this.$message.success('评价已提交：' + body.data.grade + ' 级（均分 ' + body.data.totalScore + '）')
      }).catch(showError)
    },
    blacklistAdd() {
      http.post('/thd/blacklist', this.blForm).then(body => {
        this.$notify.warning({ title: '黑名单已生效', message: '记录 id=' + body.data.id + '，在场授权已自动冻结' })
      }).catch(showError)
    }
  }
}
</script>
<style scoped>
.thd-danger { color: var(--danger); }
.thd-danger:hover { color: var(--danger-ink, #B3261E); }
.muted { color: var(--ink-3); font-size: 12px; }
</style>
