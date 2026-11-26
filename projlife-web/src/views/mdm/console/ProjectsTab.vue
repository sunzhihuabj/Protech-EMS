<template>
  <div>
    <!-- ① PtFilterBar 筛选（对齐 GET /api/v1/mdm/projects：Controller 实参 PageReq(pageNum/pageSize)
         + keyword(stdName/shortName/projectCode 三列 LIKE，MdProjectService.page 核实) + status(eq) + farmId(eq，本页无入参不收)；
         原 placeholder"标准名/风场"与后端 keyword 实搜字段不符已纠正。
         注意：本组件 collapsed 传 true 且字段 ≤8 时筛选行无展开入口（永久隐藏），为守"功能零降级"传 :collapsed="false"） -->
    <pt-filter-bar :fields="projFields" :model.sync="projQuery" :collapsed="false" @search="onProjFilter" @reset="onProjFilter" />

    <!-- ②③④ PtTable：toolbar slot 建档向导 / 真分页（PageReq→PageResp），total 接 body.data.total（R32 教训）；
         行点击下钻详情抽屉保留 -->
    <pt-table :columns="projCols" :data="mdProjects" :loading="projLoading" :total="projTotal"
              :page.sync="projPage" @page-change="onProjPage" @row-click="openProjectDetail"
              aria-label="项目档案台账" empty-type="no-data" empty-label="项目档案"
              empty-action-text="项目建档" @empty-action="openWizard">
      <template slot="toolbar">
        <el-button v-permission="'mdm:project:create'" size="small" type="primary" icon="el-icon-guide" @click="openWizard">项目建档向导（FR-MDM-12/13/15）</el-button>
      </template>
      <template slot="cell-orderType" slot-scope="{ row }">{{ orderTypeLabel(row.orderType) }}</template>
      <template slot="cell-status" slot-scope="{ row }">
        <!-- R34：状态列字典化（MDM_PROJECT_STATUS 权威值=SIGNED_PENDING/IN_PROGRESS/CLOSED，对齐 MdProjectService 状态机） -->
        <pt-status-tag :value="row.status" :dict="projStatusDict" />
      </template>
    </pt-table>
    <p class="muted" style="margin: 6px 0 0">点击行查看详情/挂产品线/加别名；建档走向导（命名规则 → 三重查重 → 12 项校验）。</p>

    <!-- 项目建档向导（FR-MDM-12 三重查重 + FR-MDM-13 命名规则 + FR-MDM-15 12 项校验） -->
    <el-dialog :close-on-click-modal="false" title="项目建档向导（PJ 编号自动取号）" :visible.sync="wizardDialog" width="min(960px, 92vw)" top="4vh">
      <el-form label-width="120px" size="small">
        <div class="wiz-section"><b>① 基础与商务（FR-MDM-15 关键 12 项）</b></div>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="订单类型" required>
              <el-select v-model="wiz.orderType" style="width: 100%" @change="genNames">
                <el-option value="OWNER_RETROFIT" label="业主技改 OWNER_RETROFIT" />
                <el-option value="OEM_INSTALL" label="整机厂初装 OEM_INSTALL" />
                <el-option value="SPARE" label="备件 SPARE" /><el-option value="MAINTENANCE" label="定检服务 MAINTENANCE" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="签约主体" required>
              <el-select v-model="wiz.customerId" filterable style="width: 100%" placeholder="选择客户主体">
                <el-option v-for="c in customers" :key="'wc'+c.id" :value="c.id" :label="c.customerName" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="12">
          <el-col :span="8">
            <el-form-item label="我方法人ID" required><el-input-number v-model="wiz.legalEntityId" :min="1" :controls="false" style="width: 100%" /></el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="台数/套数" required><el-input-number v-model="wiz.setQty" :min="1" :controls="false" style="width: 100%" /></el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="期次 phase"><el-input v-model.trim="wiz.phase" placeholder="如 一期 / II" @input="genNames" /></el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="工程责任人" required>
              <el-select v-model="wiz.engOwnerId" filterable style="width: 100%" placeholder="选择用户">
                <el-option v-for="u in users" :key="'ue'+u.id" :value="u.id" :label="u.realName || u.username" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="商务责任人" required>
              <el-select v-model="wiz.bizOwnerId" filterable style="width: 100%" placeholder="选择用户">
                <el-option v-for="u in users" :key="'ub'+u.id" :value="u.id" :label="u.realName || u.username" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>

        <div class="wiz-section"><b>② 风场（或 OEM 初装无风场 → 标记 farm_pending）</b></div>
        <el-row :gutter="12">
          <el-col :span="8">
            <el-form-item label="风场ID"><el-input-number v-model="wiz.farmId" :min="1" :controls="false" style="width: 100%" /></el-form-item>
          </el-col>
          <el-col :span="10">
            <el-form-item label="风场全称(原文)"><el-input v-model.trim="wiz.farmNameRaw" placeholder="用于查重与命名，如 华能·如东二期风电场" /></el-form-item>
          </el-col>
          <el-col :span="6">
            <el-form-item label-width="0">
              <el-checkbox v-model="wiz.farmPending" style="margin-left: 8px">暂无风场</el-checkbox>
              <el-button size="mini" type="text" @click="farmDialog = true">新建风场</el-button>
            </el-form-item>
          </el-col>
        </el-row>

        <div class="wiz-section"><b>③ 命名助手（FR-MDM-13 自动生成 + FR-MDM-14 地名提醒）</b></div>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="业主全称"><el-input v-model.trim="wiz.ownerName" placeholder="业主规范全称（生成规则入参）" /></el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="风场全称"><el-input v-model.trim="wiz.farmFullName" placeholder="生成规则入参（可同 farmNameRaw）" /></el-form-item>
          </el-col>
        </el-row>
        <div style="margin: 0 0 10px 120px">
          <el-button v-permission="'mdm:project:create'" size="mini" icon="el-icon-magic-stick" @click="genNames(true)">生成建议名</el-button>
          <span v-if="namingWarning" class="warn-text">{{ namingWarning }}</span>
        </div>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="标准名" required><el-input v-model.trim="wiz.stdName" placeholder="业主-风场-期次" /></el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="常用简称" required><el-input v-model.trim="wiz.shortName" placeholder="风场+期次" /></el-form-item>
          </el-col>
        </el-row>

        <div class="wiz-section"><b>④ 三重查重（FR-MDM-12：风场精确/简称相似/业主+地域；命中需填 ≥10 字新建理由）</b></div>
        <div style="margin: 0 0 8px 120px">
          <el-button v-permission="'mdm:project:edit'" size="mini" icon="el-icon-search" @click="runTripleCheck">执行查重</el-button>
        </div>
        <el-table v-if="dupHits.length" :data="dupHits" size="mini" border style="margin: 0 0 8px 120px; width: calc(100% - 120px)">
          <el-table-column prop="projectCode" label="档案号" width="130" />
          <el-table-column prop="stdName" label="标准名" min-width="160" show-overflow-tooltip />
          <el-table-column prop="rule" label="命中规则" width="150" />
          <el-table-column prop="reason" label="说明" min-width="130" />
        </el-table>
        <el-form-item label="新建理由">
          <el-input v-model="wiz.forceNewReason" type="textarea" :rows="2" :placeholder="dupHits.length ? '查重命中，确认新建必填（不少于 10 字）' : '未命中可不填'" />
        </el-form-item>

        <div class="wiz-section"><b>⑤ 产品线与业主（E-08 多选；业主未定 → owner_pending）</b></div>
        <el-form-item label="产品线" required>
          <el-select v-model="wiz.productLines" multiple style="width: 100%" placeholder="E-08 产品线（可多选）">
            <el-option v-for="p in productLines" :key="p" :value="p" :label="productLineLabel(p)" />
          </el-select>
        </el-form-item>
        <el-row :gutter="12">
          <el-col :span="8">
            <el-form-item label="业主主体">
              <el-select v-model="wiz.ownerId" filterable clearable style="width: 100%" placeholder="业主客户（OEM 项目可暂缺）">
                <el-option v-for="c in customers" :key="'wo'+c.id" :value="c.id" :label="c.customerName" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="主机厂 OEM">
              <el-select v-model="wiz.oemId" filterable clearable style="width: 100%" placeholder="OEM 客户（选填）">
                <el-option v-for="c in customers" :key="'wm'+c.id" :value="c.id" :label="c.customerName" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label-width="0"><el-checkbox v-model="wiz.ownerPending" style="margin-left: 8px">业主未定（owner_pending）</el-checkbox></el-form-item>
          </el-col>
        </el-row>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="wizardDialog = false">取消</el-button>
        <el-button size="small" type="primary" :disabled="!wizReady" @click="createProject">提交建档</el-button>
      </div>
    </el-dialog>

    <!-- 新建风场弹窗 -->
    <el-dialog :close-on-click-modal="false" title="新建风场（WF 编号）" :visible.sync="farmDialog" width="480px" append-to-body>
      <el-form label-width="100px" size="small">
        <el-form-item label="风场名称" required><el-input v-model.trim="farmForm.farmName" placeholder="全称，如 华能·如东二期风电场" /></el-form-item>
        <el-row :gutter="8">
          <el-col :span="8"><el-form-item label="省"><el-input v-model.trim="farmForm.province" /></el-form-item></el-col>
          <el-col :span="8"><el-form-item label="市"><el-input v-model.trim="farmForm.city" /></el-form-item></el-col>
          <el-col :span="8"><el-form-item label="县"><el-input v-model.trim="farmForm.county" /></el-form-item></el-col>
        </el-row>
        <el-row :gutter="8">
          <el-col :span="12"><el-form-item label="容量(MW)"><el-input-number v-model="farmForm.capacityMw" :min="0" :controls="false" style="width: 100%" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="期次数"><el-input-number v-model="farmForm.phaseCount" :min="1" :controls="false" style="width: 100%" /></el-form-item></el-col>
        </el-row>
        <el-form-item label="业主客户">
          <el-select v-model="farmForm.ownerId" filterable clearable style="width: 100%">
            <el-option v-for="c in customers" :key="'wf'+c.id" :value="c.id" :label="c.customerName" />
          </el-select>
        </el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="farmDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="createFarm">建档并回填ID</el-button>
      </div>
    </el-dialog>

    <!-- 项目详情抽屉 -->
    <el-drawer :visible.sync="detailDrawer" title="项目档案详情" size="480px">
      <div v-if="detail" style="padding: 0 20px">
        <el-descriptions :column="1" size="small" border>
          <el-descriptions-item label="档案号">{{ detail.projectCode }}</el-descriptions-item>
          <el-descriptions-item label="标准名">{{ detail.stdName }}</el-descriptions-item>
          <el-descriptions-item label="简称">{{ detail.shortName }}</el-descriptions-item>
          <el-descriptions-item label="风场">{{ detail.farmNameRaw || detail.farmId || '—' }}</el-descriptions-item>
          <el-descriptions-item label="订单类型">{{ orderTypeLabel(detail.orderType) }}</el-descriptions-item>
          <el-descriptions-item label="期次/台数">{{ detail.phase || '—' }} / {{ detail.setQty || '—' }}</el-descriptions-item>
          <el-descriptions-item label="产品线">{{ detail.productLines || '—' }}</el-descriptions-item>
          <el-descriptions-item label="状态">{{ dictLabel(projStatusDict, detail.status) || '—' }}</el-descriptions-item>
        </el-descriptions>
        <div class="wiz-section" style="margin-top: 14px"><b>挂产品子项（FR-MDM-16 一期次一产品线一档案）</b></div>
        <el-form inline size="small">
          <el-form-item>
            <el-select v-model="pdForm.productLine" size="small" placeholder="产品线" style="width: 140px">
              <el-option v-for="p in productLines" :key="'pd'+p" :value="p" :label="productLineLabel(p)" />
            </el-select>
          </el-form-item>
          <el-form-item><el-input-number v-model="pdForm.setQty" :min="1" :controls="false" size="small" placeholder="台数" style="width: 100px" /></el-form-item>
          <el-form-item>
            <el-button v-permission="'mdm:project:edit'" size="small" type="primary" plain @click="addProduct">挂接</el-button>
          </el-form-item>
        </el-form>
        <div class="wiz-section"><b>项目别名（查重相似度匹配依据）</b></div>
        <el-form inline size="small">
          <el-form-item><el-input v-model.trim="paForm.aliasName" size="small" placeholder="别名" style="width: 160px" /></el-form-item>
          <el-form-item>
            <el-button v-permission="'mdm:project:create'" size="small" type="primary" plain @click="addProjectAlias">加别名</el-button>
          </el-form-item>
        </el-form>
      </div>
    </el-drawer>
  </div>
</template>

<script>
import http from '@/api/request'
import { showError } from '@/api/request'
import { PtFilterBar, PtTable, PtStatusTag } from '@/components/pt'
import { dictLabel, dictOptions, MDM_PROJECT_STATUS } from '@/dicts/common'

/** E-07 订单类型 */
const ORDER_TYPES = { OWNER_RETROFIT: '业主技改', OEM_INSTALL: '整机厂初装', SPARE: '备件', MAINTENANCE: '定检服务' }
/** E-08 产品线 11 值（V3 种子） */
const PRODUCT_LINES = ['LADDER', 'CLIMBER', 'CLIMB', 'RAIL', 'CCTV', 'FIRE', 'COVER', 'ROPE', 'AUDIO', 'SENSOR', 'OTHER']
const PRODUCT_LINE_NAMES = { LADDER: '升降机', CLIMBER: '免爬器', CLIMB: '爬梯', RAIL: '导轨', CCTV: '视频监控', FIRE: '自动消防', COVER: '自动盖板', ROPE: '钢丝绳', AUDIO: '声频', SENSOR: '感温磁', OTHER: '其他' }

export default {
  name: 'MdmProjectsTab',
  components: { PtFilterBar, PtTable, PtStatusTag },
  data() {
    return {
      // ① 筛选（对齐 GET /mdm/projects：keyword+status；farmId 档案页无入参不收）
      projFields: [
        { prop: 'keyword', label: '标准名/简称/档案号' },
        { prop: 'status', label: '状态', type: 'select', options: dictOptions(MDM_PROJECT_STATUS) }
      ],
      projQuery: { pageNum: 1, pageSize: 20, keyword: '', status: '' },
      projPage: { pageNum: 1, pageSize: 20 },
      // ③ 列配置（列宽策略：编码 120 | 名称 flex 200 | 状态 96-130）
      projCols: [
        { prop: 'projectCode', label: '档案号', width: 150 },
        { prop: 'stdName', label: '标准名', minWidth: 220 },
        { prop: 'shortName', label: '简称', width: 130 },
        { prop: 'farmNameRaw', label: '风场', width: 150 },
        { prop: 'orderType', label: '订单类型', width: 120 },
        { prop: 'phase', label: '期次', width: 70 },
        { prop: 'setQty', label: '台数', width: 70, type: 'num' },
        { prop: 'status', label: '状态', width: 130 }
      ],
      // R34 教训：模板用字典常量/函数必须挂实例——import 常量模板不可见（原抽屉 dictLabel(MDM_PROJECT_STATUS,…) 静默失效）
      projStatusDict: MDM_PROJECT_STATUS,
      mdProjects: [], projLoading: false, projTotal: 0,
      wizardDialog: false, wiz: {}, namingWarning: '', dupHits: [],
      farmDialog: false, farmForm: {},
      detailDrawer: false, detail: null,
      pdForm: { productLine: '', setQty: 1 }, paForm: { aliasName: '' },
      users: [],
      customers: [],
      productLines: PRODUCT_LINES
    }
  },
  computed: {
    wizReady() {
      const w = this.wiz
      const farmOk = w.farmId || w.farmPending
      const ownerOk = w.ownerId || w.ownerPending
      return !!(w.customerId && w.legalEntityId && w.orderType && farmOk && ownerOk
        && w.stdName && w.shortName && w.productLines && w.productLines.length
        && w.setQty && w.engOwnerId && w.bizOwnerId)
    }
  },
  mounted() {
    this.loadProjects()
    this.loadWizardCustomers()
  },
  methods: {
    // R34 教训：dictLabel 须挂 methods 供模板调用（原 import 函数未挂载=渲染期静默失效）
    dictLabel,
    orderTypeLabel(v) { return ORDER_TYPES[v] || v || '—' },
    productLineLabel(v) { return PRODUCT_LINE_NAMES[v] || v },
    onProjPage(p) { this.projQuery.pageNum = p.pageNum; this.projQuery.pageSize = p.pageSize; this.loadProjects() },
    onProjFilter() { this.projQuery.pageNum = 1; this.projPage.pageNum = 1; this.loadProjects() },
    loadProjects() {
      this.projLoading = true
      const params = { pageNum: this.projQuery.pageNum, pageSize: this.projQuery.pageSize }
      if (this.projQuery.keyword) params.keyword = this.projQuery.keyword
      if (this.projQuery.status) params.status = this.projQuery.status
      http.get('/mdm/projects', { params }).then(body => {
        this.mdProjects = (body.data && body.data.records) || []
        this.projTotal = (body.data && body.data.total) || 0
      }).catch(showError).finally(() => { this.projLoading = false })
    },
    loadWizardCustomers() {
      // 向导下拉自取客户清单（与客户 tab 解耦）
      http.get('/mdm/customers', { params: { pageNum: 1, pageSize: 100 } }).then(body => {
        this.customers = (body.data && body.data.records) || []
      }).catch(() => { this.customers = [] })
    },
    openWizard() {
      this.wiz = {
        orderType: '', customerId: null, legalEntityId: 1, setQty: 1, phase: '',
        engOwnerId: null, bizOwnerId: null,
        farmId: null, farmNameRaw: '', farmPending: false,
        ownerName: '', farmFullName: '', stdName: '', shortName: '',
        forceNewReason: '', productLines: [], ownerId: null, oemId: null, ownerPending: false
      }
      this.namingWarning = ''
      this.dupHits = []
      this.wizardDialog = true
      this.loadUsers()
    },
    loadUsers() {
      if (this.users.length) return
      http.get('/org/users', { params: { pageNum: 1, pageSize: 100 } }).then(body => {
        this.users = (body.data && body.data.records) || []
      }).catch(() => { this.users = [] })
    },
    genNames(manual) {
      // FR-MDM-13：业主全称 + 风场全称齐备才调规则；farmNameRaw 空时联动
      if (!this.wiz.ownerName || !this.wiz.farmFullName) return
      if (!this.wiz.farmNameRaw) this.wiz.farmNameRaw = this.wiz.farmFullName
      http.get('/mdm/projects/name-rule', {
        params: { ownerName: this.wiz.ownerName, farmFullName: this.wiz.farmFullName, phase: this.wiz.phase || undefined, orderType: this.wiz.orderType || undefined }
      }).then(body => {
        const d = body.data || {}
        if (d.stdName) this.wiz.stdName = d.stdName
        if (d.shortName) this.wiz.shortName = d.shortName
        this.namingWarning = d.namingWarning || ''
        if (manual && !d.namingWarning) this.$message.success('建议名已回填')
      }).catch(showError)
    },
    runTripleCheck() {
      http.get('/mdm/projects/triple-check', {
        params: {
          farmFullName: this.wiz.farmFullName || undefined,
          shortName: this.wiz.shortName || undefined,
          ownerId: this.wiz.ownerId || undefined
        }
      }).then(body => {
        this.dupHits = body.data || []
        this.$message.success(this.dupHits.length ? ('命中 ' + this.dupHits.length + ' 条疑似重复') : '未命中疑似重复')
      }).catch(showError)
    },
    createProject() {
      const w = this.wiz
      http.post('/mdm/projects', {
        customerId: w.customerId, ownerId: w.ownerId || null, oemId: w.oemId || null,
        legalEntityId: w.legalEntityId, orderType: w.orderType,
        farmId: w.farmId || null, farmNameRaw: w.farmNameRaw || null,
        farmPending: w.farmPending ? 1 : null,
        phase: w.phase || null, stdName: w.stdName, shortName: w.shortName,
        productLines: w.productLines, setQty: w.setQty,
        engOwnerId: w.engOwnerId, bizOwnerId: w.bizOwnerId,
        ownerPending: w.ownerPending ? 1 : null,
        forceNewReason: w.forceNewReason || null
      }).then(body => {
        this.$message.success('项目档案已建 PJ 编号自动取号，id=' + body.data)
        this.wizardDialog = false
        this.loadProjects()
        this.$emit('projects-changed')
      }).catch(showError)
    },
    openProjectDetail(row) {
      http.get(`/mdm/projects/${row.id}`).then(body => {
        this.detail = body.data || row
        this.detailDrawer = true
      }).catch(() => {
        this.detail = row
        this.detailDrawer = true
      })
    },
    addProduct() {
      if (!this.pdForm.productLine) { this.$message.warning('选择产品线'); return }
      http.post(`/mdm/projects/${this.detail.id}/products`, this.pdForm).then(() => {
        this.$message.success('产品子项已挂接')
        this.pdForm = { productLine: '', setQty: 1 }
        this.openProjectDetail(this.detail)
      }).catch(showError)
    },
    addProjectAlias() {
      if (!this.paForm.aliasName) { this.$message.warning('别名必填'); return }
      http.post(`/mdm/projects/${this.detail.id}/aliases`, this.paForm).then(() => {
        this.$message.success('别名已登记（三重查重相似度即生效）')
        this.paForm = { aliasName: '' }
      }).catch(showError)
    },
    createFarm() {
      if (!this.farmForm.farmName) { this.$message.warning('风场名称必填'); return }
      http.post('/mdm/farms', this.farmForm).then(body => {
        this.$message.success('风场已建档 id=' + body.data)
        this.wiz.farmId = body.data
        if (!this.wiz.farmNameRaw && !this.wiz.farmFullName) {
          this.wiz.farmNameRaw = this.farmForm.farmName
          this.wiz.farmFullName = this.farmForm.farmName
        }
        this.farmDialog = false
        this.farmForm = {}
      }).catch(showError)
    }
  }
}
</script>

<style scoped>
.warn-text { color: var(--warn); font-size: 12px; margin-left: 8px; }
.muted { color: var(--ink-3); font-size: 12px; }
.spacer { flex: 1; }
.wiz-section {
  font-size: 13px; color: var(--ink-2);
  border-left: 3px solid var(--pri-500, #1F7B8C); padding-left: 8px; margin: 10px 0;
}
</style>
