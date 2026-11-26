<template>
  <!-- SPRINT-UID-R20：供应商准入对齐真实契约——列表接 GET /scm/suppliers（反向断链修复）、
       准入详情接 GET /suppliers/{id}/onboarding（此前本地假 stage）、注册语义纠正
       （md_supplier 建档在主数据工作台 /mdm/suppliers-register，此处建准入档案） -->
  <div class="pl-page">
    <el-card shadow="never" :body-style="{ padding: '16px' }">
      <!-- ① PtFilterBar 筛选（对齐 GET /api/v1/scm/suppliers：Controller 实参 PageReq(pageNum/pageSize)+status(eq)+keyword(supplierName
           LIKE)——grep ScmController/ScmService 核实三参均真支持且 selectPage 真分页回 total；R35 报告"无分页"已过时，本页照 PO 全量四段接线。
           注意：本组件 collapsed 传 true 且字段 ≤8 时筛选行无展开入口（永久隐藏），为守"功能零降级"传 :collapsed="false"） -->
      <pt-filter-bar :fields="supFields" :model.sync="query" :collapsed="false" @search="onFilter" @reset="onFilter" />

      <!-- ②③④ PtTable：toolbar slot 准入操作 / 真分页 total 接 body.data.total（R32 教训）；
           状态/黑名单字典化（dict 常量 data 挂载——R34 静默失效教训）；注册准入/阶段推进弹窗 R32 裁决 HEAD 契约形态不动 -->
      <pt-table :columns="supCols" :data="suppliers" :loading="loading" :total="total"
                :page.sync="page" @page-change="onPage"
                aria-label="供应商台账" empty-type="no-data" empty-label="供应商"
                empty-hint="先在主数据工作台建档，再注册五阶准入">
        <template slot="toolbar">
          <el-button v-permission="'mdm:supplier:manage'" size="small" icon="el-icon-office-building" @click="$router.push('/mdm/project')">去主数据建档</el-button>
          <el-button v-permission="'scm:supplier:manage'" size="small" type="primary" icon="el-icon-plus" @click="registerDialog = true">注册准入档案</el-button>
        </template>
        <template slot="cell-status" slot-scope="{ row }">
          <pt-status-tag :value="row.status || 'PENDING'" :dict="supStatusDict" />
        </template>
        <template slot="cell-blacklistFlag" slot-scope="{ row }">
          <el-tag v-if="row.blacklistFlag === 1" size="mini" type="danger">在列</el-tag>
          <span v-else class="muted">—</span>
        </template>
        <template slot="actions" slot-scope="{ row }">
          <el-button v-permission="'scm:supplier:manage'" size="mini" type="text" @click.stop="openRegisterOnboarding(row)">注册准入</el-button>
          <el-button v-permission="'scm:supplier:manage'" size="mini" type="text" @click.stop="viewOnboarding(row)">准入详情</el-button>
        </template>
      </pt-table>
    </el-card>

    <!-- 注册准入档案弹窗（FR-SCM-01：对已建档 md_supplier 建准入档案；SEC-R28 合并取 HEAD——
         后端契约 register(supplierId) 未变，dev 侧名称/信用代码入参为未接线半成品） -->
    <el-dialog :close-on-click-modal="false" title="注册准入档案（五阶准入第 1 阶）" :visible.sync="registerDialog" width="440px">
      <el-form label-width="130px" size="small">
        <el-form-item label="供应商ID" required><el-input-number v-model="registerForm.supplierId" :min="1" :controls="false" style="width: 100%" /></el-form-item>
      </el-form>
      <p class="muted" style="margin: 0">准入档案挂在 md_supplier 之上；新供应商请先在主数据工作台「供应商注册」建档。</p>
      <div slot="footer">
        <el-button size="small" @click="registerDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="register">注册</el-button>
      </div>
    </el-dialog>

    <!-- 阶段推进弹窗（passed=false → REJECTED 终态；APPROVED 自动置 md_supplier 合格） -->
    <el-dialog :close-on-click-modal="false" title="准入阶段推进" :visible.sync="advDialog" width="440px">
      <div v-if="advTarget" class="muted" style="margin-bottom: 8px">当前阶段：{{ stageLabel(advTarget.currentStage) }}</div>
      <el-form label-width="90px" size="small">
        <el-form-item label="审核结论" required>
          <el-radio-group v-model="advForm.passed">
            <el-radio :label="true">通过，进入下一阶</el-radio>
            <el-radio :label="false">不通过（终态拒绝）</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="审核意见"><el-input v-model="advForm.auditResult" type="textarea" :rows="2" placeholder="资质核验/送检结论等" /></el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="advDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="doAdvance">提交</el-button>
      </div>
    </el-dialog>

    <!-- 五阶准入详情抽屉 -->
    <el-drawer :visible.sync="onboardingDrawer" size="45%" title="五阶准入详情">
      <div style="padding: 0 16px">
        <template v-if="onboarding">
          <el-descriptions :column="1" size="small" border style="margin-bottom: 16px">
            <el-descriptions-item label="当前阶段">{{ stageLabel(onboarding.currentStage) }}</el-descriptions-item>
            <el-descriptions-item label="阶段状态">
              <pt-status-tag :value="onboarding.stageStatus || 'PENDING'" :dict="stageStatusDict" />
            </el-descriptions-item>
            <el-descriptions-item label="审核意见">{{ onboarding.auditResult || '—' }}</el-descriptions-item>
            <el-descriptions-item label="最终评定">{{ onboarding.finalLevel || '—' }}</el-descriptions-item>
          </el-descriptions>
          <el-button v-if="onboarding.currentStage !== 'APPROVED' && onboarding.currentStage !== 'REJECTED'"
                     v-permission="'scm:supplier:manage'" size="small" type="primary" plain @click="openAdvance(onboarding)">推进下一阶</el-button>
        </template>
        <el-empty v-else description="该供应商尚无准入档案（先注册准入）" :image-size="60" />
        <el-steps :active="stageIndex" direction="vertical" style="margin: 16px 0">
          <el-step v-for="s in stages" :key="s.code" :title="s.label" :description="s.desc"
                   :status="stageIndex > s.step ? 'finish' : stageIndex === s.step ? 'process' : 'wait'" />
        </el-steps>
      </div>
    </el-drawer>
  </div>
</template>
<script>
import { PtFilterBar, PtTable, PtStatusTag } from '@/components/pt'
import http, { showError } from '@/api/request'
import { dictOptions } from '@/dicts/common'

/** 档案状态（md_supplier.status：建档置 PENDING（CustomerService.registerSupplier）、
 *  准入 APPROVED 自动置 QUALIFIED（ScmService）；FROZEN=实体注释"暂停"预留。
 *  字典串暂维护于本页常量（dicts/scm.js 非本批名下文件不擅动），待归口方迁入） */
const SUPPLIER_STATUS = 'PENDING:待准入,QUALIFIED:合格供方,FROZEN:冻结'
/** 准入阶段状态（scm_supplier_onboarding.stageStatus） */
const STAGE_STATUS = 'PENDING:进行中,PASSED:已通过,FAILED:未通过'

/** 与后端 ScmService.STAGES 一致（REJECTED 为拒绝终态） */
const STAGES = [
  { code: 'REGISTERED', step: 1, label: '注册', desc: '基础信息登记' },
  { code: 'QUALIFIED', step: 2, label: '资质审核', desc: '三证/体系认证核验' },
  { code: 'VISITED', step: 3, label: '现场考察', desc: '实地评审' },
  { code: 'SAMPLED', step: 4, label: '样品送检', desc: '首批样品 IQC 检验' },
  { code: 'APPROVED', step: 5, label: '合格供方', desc: '准入完成（自动置合格）' }
]
const STAGE_MAP = {}
STAGES.forEach(s => { STAGE_MAP[s.code] = s })

export default {
  name: 'Supplier',
  components: { PtFilterBar, PtTable, PtStatusTag },
  data() {
    return {
      stages: STAGES,
      // ① 筛选（对齐 GET /scm/suppliers：keyword+status，三参均后端真支持）
      supFields: [
        { prop: 'keyword', label: '供应商名称' },
        { prop: 'status', label: '档案状态', type: 'select', options: dictOptions(SUPPLIER_STATUS) }
      ],
      // ③ 列配置（列宽策略：编码 120 | 名称 flex 200 | 状态 96）
      supCols: [
        { prop: 'supplierCode', label: '编码', width: 110 },
        { prop: 'supplierName', label: '供应商名称', minWidth: 180 },
        { prop: 'creditCode', label: '统一社会信用代码', width: 180 },
        { prop: 'status', label: '档案状态', width: 100 },
        { prop: 'blacklistFlag', label: '黑名单', width: 80 }
      ],
      // R34 教训：模板用字典常量必须 data 挂载（原模板内联 dict 串——迁常量+挂载，禁内联串）
      supStatusDict: SUPPLIER_STATUS,
      stageStatusDict: STAGE_STATUS,
      query: { pageNum: 1, pageSize: 20, keyword: '', status: '' },
      suppliers: [], loading: false, total: 0,
      page: { pageNum: 1, pageSize: 20 },
      registerDialog: false, registerForm: { supplierId: null },
      advDialog: false, advTarget: null, advForm: { passed: true, auditResult: '' },
      onboardingDrawer: false, onboarding: null, stageIndex: 0
    }
  },
  mounted() { this.load() },
  methods: {
    stageLabel(code) { return STAGE_MAP[code] ? STAGE_MAP[code].label : (code || '—') },
    onPage(p) { this.query.pageNum = p.pageNum; this.query.pageSize = p.pageSize; this.load() },
    onFilter() { this.query.pageNum = 1; this.page.pageNum = 1; this.load() },
    load() {
      this.loading = true
      const params = { pageNum: this.query.pageNum, pageSize: this.query.pageSize }
      if (this.query.keyword) params.keyword = this.query.keyword
      if (this.query.status) params.status = this.query.status
      http.get('/scm/suppliers', { params }).then(body => {
        const pageData = body.data || {}
        this.suppliers = pageData.records || []
        this.total = pageData.total || 0
      }).catch(showError).finally(() => { this.loading = false })
    },
    register() {
      if (!this.registerForm.supplierId) { this.$message.warning('供应商ID必填'); return }
      http.post(`/scm/suppliers/${this.registerForm.supplierId}/register`).then(() => {
        this.$message.success('准入档案已注册（REGISTERED，可开始推进）')
        this.registerDialog = false
        this.load()
      }).catch(showError)
    },
    openRegisterOnboarding(row) {
      this.registerForm = { supplierId: row.id }
      this.registerDialog = true
    },
    viewOnboarding(row) {
      this.onboardingDrawer = true
      http.get(`/scm/suppliers/${row.id}/onboarding`).then(body => {
        this.onboarding = body.data
        this.stageIndex = this.onboarding ? (STAGE_MAP[this.onboarding.currentStage] ? STAGE_MAP[this.onboarding.currentStage].step : 0) : 0
      }).catch(() => { this.onboarding = null; this.stageIndex = 0 })
    },
    openAdvance(onboarding) {
      this.advTarget = onboarding
      this.advForm = { passed: true, auditResult: '' }
      this.advDialog = true
    },
    doAdvance() {
      http.post(`/scm/suppliers/${this.advTarget.supplierId}/advance`, this.advForm).then(body => {
        const next = body.data && body.data.currentStage
        this.$message.success(next === 'REJECTED' ? '已标记不通过（REJECTED 终态）' : '推进至：' + this.stageLabel(next))
        this.advDialog = false
        this.load()
        if (this.onboardingDrawer) this.viewOnboarding({ id: this.advTarget.supplierId })
      }).catch(showError)
    }
  }
}
</script>
<style scoped>
.muted { color: var(--ink-3); font-size: 12px; }
.spacer { flex: 1; }
</style>
