<template>
  <div>
    <div class="pl-toolbar">
      <el-button v-permission="'eng:install'" size="small" type="primary" icon="el-icon-plus" @click="unitDialog = true">机组建档</el-button>
      <el-button v-permission="'eng:rect:manage'" size="small" type="warning" plain icon="el-icon-document-add" @click="rectDialog = true">登记整改</el-button>
      <span class="muted">项目ID</span>
      <el-input-number v-model="unitProjectId" :min="1" :controls="false" size="small" style="width: 90px" />
      <el-button size="small" v-permission="'eng:install'" icon="el-icon-circle-check" @click="rectOpenCheck">验收前检查</el-button>
    </div>
    <el-alert v-if="rectCheckResult !== null" :title="rectCheckResult" :type="rectCheckResult.indexOf('可提交') !== -1 ? 'success' : 'warning'"
              :closable="true" show-icon style="margin-bottom: 8px" @close="rectCheckResult = null" />
    <!-- ①②③④ 四段范式（模式=scm/PurchaseOrder）：el-table→pt-table。
         机组台账：GET /eng/units 为 PageReq(pageNum/pageSize)+projectId/status 真分页（EngController.units→PageResp），
         total 接 body.data.total 真值（R32 教训，原页写死 pageNum=1/pageSize=50）；E-29 推进操作保留 -->
    <pt-table :columns="unitColumns" :data="units" :loading="unitLoading" :total="unitTotal"
              :page.sync="unitPage" @page-change="onUnitPage"
              aria-label="机组台账" empty-type="no-data" empty-label="机组"
              empty-action-text="机组建档" @empty-action="unitDialog = true">
      <template slot="cell-status" slot-scope="{ row }">
        <!-- E-29 机组状态：字典常量 data 挂载（R34/R35-3 教训：原为模板内联字典串，eng 域字典待统一迁 @/dicts/eng） -->
        <pt-status-tag :value="row.status || 'TO_INSTALL'" :dict="unitStatusDict" />
      </template>
      <template slot="actions" slot-scope="{ row }">
        <el-button v-if="nextUnitStatus(row.status)" v-permission="'eng:install'" size="mini" type="text" @click.stop="advanceUnit(row)">推进至{{ unitStatusLabel(nextUnitStatus(row.status)) }}</el-button>
      </template>
    </pt-table>
    <h4 class="muted" style="margin: 14px 0 6px">整改单（PENDING → DOING → TO_REVIEW → PASSED → CLOSED；复核不通过回 DOING）</h4>
    <!-- 整改台账：GET /eng/rectifications 同为 PageReq+projectId/status 真分页（EngController.rectifications→PageResp）；
         状态机推进/复核驳回操作保留 -->
    <pt-table :columns="rectColumns" :data="rects" :loading="rectLoading" :total="rectTotal"
              :page.sync="rectPage" @page-change="onRectPage"
              aria-label="整改台账" empty-type="no-data" empty-label="整改单"
              empty-action-text="登记整改" @empty-action="rectDialog = true">
      <template slot="cell-status" slot-scope="{ row }">
        <!-- 整改状态机：字典常量 data 挂载（R34/R35-3 教训） -->
        <pt-status-tag :value="row.status || 'PENDING'" :dict="rectStatusDict" />
      </template>
      <template slot="actions" slot-scope="{ row }">
        <el-button v-if="nextRectAction(row.status)" v-permission="'eng:rect:manage'" size="mini" type="text" @click.stop="advanceRect(row)">{{ nextRectAction(row.status).label }}</el-button>
      </template>
    </pt-table>

    <!-- 机组建档弹窗（FR-ENG-21：U-P{项目}-{3位}，productLines 必填） -->
    <el-dialog :close-on-click-modal="false" title="机组建档（一机一档 U-P{项目}-{3位}）" :visible.sync="unitDialog" width="500px">
      <el-form label-width="110px" size="small">
        <el-form-item label="项目档案ID" required><el-input-number v-model="unitForm.mdProjectId" :min="1" :controls="false" style="width: 100%" /></el-form-item>
        <el-form-item label="机位名" required><el-input v-model.trim="unitForm.unitName" placeholder="如 A01" /></el-form-item>
        <el-form-item label="机型"><el-input v-model.trim="unitForm.turbineModel" /></el-form-item>
        <el-form-item label="机组序列号"><el-input v-model.trim="unitForm.turbineSn" /></el-form-item>
        <el-form-item label="产品线" required>
          <el-select v-model="unitForm.productLine" style="width: 100%" placeholder="E-08 单值（追溯依据）">
            <el-option value="LADDER" label="升降机 LADDER" /><el-option value="CLIMBER" label="免爬器 CLIMBER" />
            <el-option value="CLIMB" label="爬梯 CLIMB" /><el-option value="RAIL" label="导轨 RAIL" />
            <el-option value="CCTV" label="视频监控 CCTV" /><el-option value="FIRE" label="自动消防 FIRE" />
            <el-option value="COVER" label="自动盖板 COVER" /><el-option value="ROPE" label="钢丝绳 ROPE" />
            <el-option value="AUDIO" label="声频 AUDIO" /><el-option value="SENSOR" label="感温磁 SENSOR" />
            <el-option value="OTHER" label="其他 OTHER" />
          </el-select>
        </el-form-item>
        <el-form-item label="安装位置"><el-input v-model.trim="unitForm.locationDesc" /></el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="unitDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="createUnit">建档</el-button>
      </div>
    </el-dialog>

    <!-- 整改登记弹窗（FR-ENG-14：三来源 RECT- 编号，超期升级 UC-ENG-08） -->
    <el-dialog :close-on-click-modal="false" title="登记整改（RECT 编号自动取号）" :visible.sync="rectDialog" width="520px">
      <el-form label-width="100px" size="small">
        <el-form-item label="项目ID" required><el-input-number v-model="rectForm.projectId" :min="1" :controls="false" style="width: 100%" /></el-form-item>
        <el-form-item label="机组ID"><el-input-number v-model="rectForm.unitId" :min="1" :controls="false" style="width: 100%" /></el-form-item>
        <el-form-item label="问题描述" required><el-input v-model="rectForm.problemDesc" type="textarea" :rows="2" /></el-form-item>
        <el-form-item label="整改要求"><el-input v-model="rectForm.requirement" type="textarea" :rows="2" placeholder="验收标准/复检要求" /></el-form-item>
        <el-form-item label="整改期限"><el-date-picker v-model="rectForm.deadline" type="date" value-format="yyyy-MM-dd" style="width: 100%" placeholder="超期升级（UC-ENG-08）" /></el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="rectDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="createRect">登记</el-button>
      </div>
    </el-dialog>
  </div>
</template>

<script>
import http, { showError } from '@/api/request'
import { PtTable, PtStatusTag } from '@/components/pt'
// dictLabel 单一来源（common）；unitStatusLabel/推进文案改走字典，消除双份硬编码
import { dictLabel } from '@/dicts/common'

export default {
  name: 'EngUnitsTab',
  components: { PtTable, PtStatusTag },
  data() {
    return {
      // 状态字典 data 挂载（R34/R35-3 教训：Vue2 模板不解析模块作用域导入；原模板内联串上收为常量，
      // eng 域字典文件后续统一迁 @/dicts/eng，本次不动 dicts 目录）
      unitStatusDict: 'TO_INSTALL:待安装,INSTALLING:安装中,TO_DEBUG:待调试,DEBUGGING:调试中,ACCEPTED:已验收',
      rectStatusDict: 'PENDING:待整改,DOING:整改中,TO_REVIEW:待复核,PASSED:复核通过,CLOSED:已闭环',
      unitColumns: [
        { prop: 'unitNo', label: '机组编号', width: 170 },
        { prop: 'unitName', label: '机位', width: 90 },
        { prop: 'turbineModel', label: '机型', width: 110 },
        { prop: 'turbineSn', label: '序列号', width: 140 },
        { prop: 'locationDesc', label: '安装位置', minWidth: 120 },
        { prop: 'status', label: 'E-29 状态', width: 110 }
      ],
      rectColumns: [
        { prop: 'rectNo', label: '整改单号', width: 150 },
        { prop: 'problemDesc', label: '问题描述', minWidth: 180 },
        { prop: 'requirement', label: '整改要求', minWidth: 140 },
        { prop: 'deadline', label: '期限', width: 100 },
        { prop: 'status', label: '状态', width: 100 }
      ],
      unitDialog: false, unitForm: {},
      units: [], unitLoading: false, unitTotal: 0, unitProjectId: null,
      unitPage: { pageNum: 1, pageSize: 20 },
      rectDialog: false, rectForm: {},
      rects: [], rectLoading: false, rectTotal: 0,
      rectPage: { pageNum: 1, pageSize: 20 },
      rectCheckResult: null
    }
  },
  watch: {
    // 项目ID变化联动机组/整改列表过滤（R20）：过滤条件变更重置到第 1 页
    unitProjectId() {
      this.unitPage.pageNum = 1
      this.rectPage.pageNum = 1
      this.loadUnits()
      this.loadRects()
    }
  },
  mounted() {
    this.loadUnits()
    this.loadRects()
  },
  methods: {
    dictLabel,
    /* ---------- SPRINT-UID-R20：机组一机一档（E-29）+ 整改闭环（UC-ENG-08）；服务端真分页 ---------- */
    onUnitPage(p) { this.unitPage = { pageNum: p.pageNum, pageSize: p.pageSize }; this.loadUnits() },
    onRectPage(p) { this.rectPage = { pageNum: p.pageNum, pageSize: p.pageSize }; this.loadRects() },
    loadUnits() {
      this.unitLoading = true
      const params = { pageNum: this.unitPage.pageNum, pageSize: this.unitPage.pageSize }
      if (this.unitProjectId) params.projectId = this.unitProjectId
      http.get('/eng/units', { params }).then(body => {
        this.units = (body.data && body.data.records) || []
        this.unitTotal = (body.data && body.data.total) || 0
      }).catch(showError).finally(() => { this.unitLoading = false })
    },
    createUnit() {
      if (!this.unitForm.mdProjectId || !this.unitForm.unitName || !this.unitForm.productLine) {
        this.$message.warning('项目档案/机位名/产品线必填')
        return
      }
      http.post('/eng/units', { ...this.unitForm, productLines: this.unitForm.productLine }).then(body => {
        this.$message.success('机组已建档 ' + (typeof body.data === 'object' ? body.data.unitNo : body.data))
        this.unitDialog = false
        this.unitForm = {}
        this.loadUnits()
      }).catch(showError)
    },
    nextUnitStatus(status) {
      // 对齐后端 E-29 合法迁移表
      return { TO_INSTALL: 'INSTALLING', INSTALLING: 'TO_DEBUG', TO_DEBUG: 'ACCEPTED', DEBUGGING: 'ACCEPTED' }[status] || null
    },
    unitStatusLabel(s) {
      // 走 E-29 字典（原字面量映射与之重复）；未知值 dictLabel 回退原值
      return dictLabel(this.unitStatusDict, s) || s
    },
    advanceUnit(row) {
      const target = this.nextUnitStatus(row.status)
      this.$confirm(`机组 ${row.unitNo} 推进至 ${this.unitStatusLabel(target)}？验收将自动起算 24 个月质保。`, 'E-29 状态推进').then(() => {
        http.post(`/eng/units/${row.id}/advance`, { targetStatus: target }).then(() => {
          this.$message.success('已推进至 ' + this.unitStatusLabel(target))
          this.loadUnits()
        }).catch(showError)
      }).catch(() => {})
    },
    loadRects() {
      this.rectLoading = true
      const params = { pageNum: this.rectPage.pageNum, pageSize: this.rectPage.pageSize }
      if (this.unitProjectId) params.projectId = this.unitProjectId
      http.get('/eng/rectifications', { params }).then(body => {
        this.rects = (body.data && body.data.records) || []
        this.rectTotal = (body.data && body.data.total) || 0
      }).catch(showError).finally(() => { this.rectLoading = false })
    },
    createRect() {
      if (!this.rectForm.projectId || !this.rectForm.problemDesc) {
        this.$message.warning('项目与问题描述必填（FR-ENG-14）')
        return
      }
      http.post('/eng/rectifications', { ...this.rectForm, sourceType: 'MANUAL' }).then(body => {
        this.$message.success('整改单 ' + (typeof body.data === 'object' ? body.data.rectNo : body.data) + ' 已登记')
        this.rectDialog = false
        this.rectForm = {}
        this.loadRects()
      }).catch(showError)
    },
    nextRectAction(status) {
      // 对齐后端整改状态机：PENDING→DOING→TO_REVIEW→PASSED→CLOSED；TO_REVIEW 可回 DOING
      return {
        PENDING: { target: 'DOING', label: '开始整改' },
        DOING: { target: 'TO_REVIEW', label: '提请复核' },
        TO_REVIEW: { target: 'PASSED', label: '复核通过' },
        PASSED: { target: 'CLOSED', label: '闭环归档' }
      }[status] || null
    },
    advanceRect(row) {
      const act = this.nextRectAction(row.status)
      if (row.status === 'TO_REVIEW') {
        // 复核：通过或回退（回退必填原因）
        this.$confirm(`复核 ${row.rectNo}：通过进入 PASSED，或驳回回 DOING？`, '整改复核', {
          distinguishCancelAndClose: true,
          confirmButtonText: '复核通过',
          cancelButtonText: '驳回回退'
        }).then(() => {
          return http.post(`/eng/rectifications/${row.id}/advance`, { targetStatus: 'PASSED' })
            .then(() => { this.$message.success('复核通过'); this.loadRects() })
        }).catch(action => {
          if (action !== 'cancel') return
          return this.$prompt('驳回原因（必填，将回退整改中）', '复核驳回')
            .then(({ value }) => http.post(`/eng/rectifications/${row.id}/advance`, { targetStatus: 'DOING', rejectReason: value }))
            .then(() => { this.$message.success('已驳回回 DOING'); this.loadRects() })
            .catch(err => { if (err !== 'cancel') showError(err) })
        }).catch(showError)
        return
      }
      http.post(`/eng/rectifications/${row.id}/advance`, { targetStatus: act.target }).then(() => {
        this.$message.success(act.label + '完成')
        this.loadRects()
      }).catch(showError)
    },
    rectOpenCheck() {
      if (!this.unitProjectId) { this.$message.warning('输入项目ID'); return }
      http.get(`/eng/projects/${this.unitProjectId}/rect-open-check`).then(body => {
        this.rectCheckResult = body.data || '无未闭环整改，可提交整体验收'
        this.$message.success('检查通过：无未闭环整改')
      }).catch(err => {
        // 400 = 存在未闭环整改（FR-ENG-08 前置校验）
        const resp = err && err.response
        if (resp && resp.data && resp.data.message) {
          this.rectCheckResult = resp.data.message
        } else {
          showError(err)
        }
      })
    }
  }
}
</script>

<style scoped>
/* 原模板引用 muted 但未定义（同目录 sibling tab 均本地定义）——补齐令牌取色 */
.muted { color: var(--ink-3); font-size: 12px; }
</style>
