<template>
  <div class="pl-page">
    <el-card shadow="never">
      <!-- ① PtFilterBar 筛选（筛选参数对齐后端 GET /api/v1/plm/bom：Controller page 实参为
           form/view/productLine——原页面发送的 bomForm/bomView 参数名后端从不消费（筛选实际失效），
           本次对齐修正；keyword/status 后端 page 不支持，按"不造假"裁决不加） -->
      <pt-filter-bar :fields="filterFields" :model.sync="query" collapsed @search="onFilter" @reset="onFilter" />

      <!-- ②③④ PtTable：toolbar slot 操作 / cell 插槽承载原模板 / 内置分页（page-change 回写 query 后 load） -->
      <pt-table :columns="columns" :data="records" :loading="loading" :total="total"
                :page.sync="page" @page-change="onPage"
                aria-label="BOM 台账" empty-type="no-data" empty-label="BOM"
                empty-action-text="新建 BOM" @empty-action="openCreate">
        <template slot="toolbar">
          <el-button v-permission="'bom:create'" size="small" type="primary" icon="el-icon-plus" @click="openCreate">新建 BOM</el-button>
        </template>
        <template slot="cell-bomForm" slot-scope="{ row }">
          <el-tag size="mini" :type="row.bomForm === 'A' ? 'success' : row.bomForm === 'B' ? '' : 'warning'">
            {{ dictLabel(BOM_FORM, row.bomForm) }}
          </el-tag>
        </template>
        <template slot="cell-isCurrent" slot-scope="{ row }">
          <el-tag v-if="row.isCurrent" size="mini" type="success">现行</el-tag>
        </template>
        <template slot="cell-status" slot-scope="{ row }">
          <pt-status-tag :value="row.status" :dict="BOM_STATUS" />
        </template>
        <template slot="actions" slot-scope="{ row }">
          <el-button v-if="row.status === 'DRAFT'" size="mini" type="text" @click="addLine(row)">加行</el-button>
          <el-button v-if="row.status === 'DRAFT'" size="mini" type="text" @click="validate(row)">13 条校验</el-button>
          <el-button v-if="row.status === 'DRAFT'" size="mini" type="text" @click="release(row)">发布</el-button>
          <el-button v-if="row.bomView === 'EBOM' && row.status === 'RELEASED'" size="mini" type="text" @click="convert(row)">转 SBOM</el-button>
          <el-button v-if="row.bomView === 'EBOM' && row.status === 'RELEASED'" size="mini" type="text" @click="derive(row)">派生项目 BOM</el-button>
          <el-button size="mini" type="text" @click="ecn(row)">ECN</el-button>
        </template>
      </pt-table>
    </el-card>

    <el-dialog :close-on-click-modal="false" title="新建 BOM（FR-PLM-11）" :visible.sync="dialog" width="520px">
      <el-form label-width="100px" size="small">
        <el-form-item label="形态（E-17）" required>
          <el-select v-model="form.bomForm" style="width: 100%" @change="form.bomView = ''">
            <el-option value="A" label="A 标准产品" /><el-option value="B" label="B 参数化定制" /><el-option value="C" label="C 系统工程" />
          </el-select>
        </el-form-item>
        <el-form-item label="视图（E-18）" required>
          <el-select v-model="form.bomView" style="width: 100%">
            <el-option v-for="v in viewsFor(form.bomForm)" :key="v.value" :value="v.value" :label="v.label" />
          </el-select>
          <div v-if="form.bomForm === 'C' && form.bomView === 'MBOM'" class="not-applicable">
            不适用（工程物料无制造过程，BR-PLM-07）
          </div>
        </el-form-item>
        <el-form-item label="产品线" required>
          <el-select v-model="form.productLine" style="width: 100%">
            <el-option v-for="p in ['LADDER', 'CLIMBER', 'CLIMB', 'RAIL', 'CCTV', 'FIRE', 'COVER', 'OTHER']" :key="p" :value="p" :label="p" />
          </el-select>
        </el-form-item>
        <el-form-item label="型号" required><el-input v-model.trim="form.productModel" placeholder="如 TLDL-300" /></el-form-item>
      </el-form>
      <span slot="footer">
        <el-button size="small" @click="dialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="save">保存</el-button>
      </span>
    </el-dialog>

    <el-dialog :close-on-click-modal="false" title="BOM 行（FR-PLM-12/13）" :visible.sync="lineDialog" width="min(960px, 92vw)">
      <pt-empty v-if="lines.length === 0" type="no-data" title="暂无 BOM 行" hint="在下方选择物料添加首行" />
      <el-table v-else :data="lines" size="mini" max-height="280">
        <el-table-column prop="lineNo" label="层级" width="70" />
        <el-table-column prop="materialCode" label="物料编码" width="110" />
        <el-table-column prop="qtyPerUnit" label="用量" width="80" />
        <el-table-column prop="unit" label="单位" width="70" />
        <el-table-column label="操作" width="80">
          <template slot-scope="{ row }">
            <el-button size="mini" type="text" @click="removeLine(row)">删行</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-divider />
      <el-form inline size="small">
        <el-form-item><el-select v-model="lineForm.materialId" filterable placeholder="物料（必选，禁手输）" style="width: 200px">
          <el-option v-for="m in materials" :key="m.id" :value="m.id" :label="`${m.materialCode} ${m.materialName}`" />
        </el-select></el-form-item>
        <el-form-item><el-input v-model.trim="lineForm.lineNo" placeholder="层级 1 / 1-1" style="width: 100px" /></el-form-item>
        <el-form-item><el-input-number v-model="lineForm.qtyPerUnit" :min="0.001" style="width: 120px" /></el-form-item>
        <el-form-item><el-input v-model.trim="lineForm.unit" placeholder="单位(PCS/M/KG)" style="width: 110px" /></el-form-item>
        <el-form-item><el-button size="small" type="primary" @click="saveLine">加行</el-button></el-form-item>
      </el-form>
      <div v-if="issues.length" class="issues">
        <div v-for="(iss, idx) in issues" :key="idx">
          <el-tag size="mini" :type="iss.level === 'ERROR' ? 'danger' : iss.level === 'WARN' ? 'warning' : 'info'">
            规则{{ iss.rule }} {{ dictLabel(VERIFY_LEVEL, iss.level) }}
          </el-tag> {{ iss.message }}
        </div>
      </div>
      <span slot="footer">
        <el-button size="small" @click="lineDialog = false">关闭</el-button>
        <el-button size="small" type="warning" @click="runValidate">跑 13 条校验</el-button>
        <el-button v-permission="'bom:release'" size="small" type="primary" @click="doRelease">发布</el-button>
      </span>
    </el-dialog>

    <el-dialog :close-on-click-modal="false" title="ECN 变更（BR-09：旧料处置必填）" :visible.sync="ecoDialog" width="560px">
      <el-form label-width="100px" size="small">
        <el-form-item label="变更类型" required>
          <el-select v-model="ecoForm.changeType" style="width: 100%">
            <el-option v-for="t in ['设计', '工艺', '替换料', '纠错']" :key="t" :value="t" :label="t" />
          </el-select>
        </el-form-item>
        <el-form-item label="变更原因" required><el-input v-model="ecoForm.changeReason" type="textarea" :rows="2" /></el-form-item>
        <el-form-item label="旧料处置方案" required>
          <el-input v-model="ecoForm.oldDisposalPlan" type="textarea" :rows="2"
                    placeholder="≥10 字：优先领用/改制/退供应商/报废/客户消化 + 说明" />
        </el-form-item>
        <el-form-item label="影响确认">
          <el-checkbox v-model="impactConfirmed">影响清单已确认（未确认拒绝进入审批）</el-checkbox>
        </el-form-item>
      </el-form>
      <span slot="footer">
        <el-button size="small" @click="ecoDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="saveEco">提交（ECN 编号）</el-button>
      </span>
    </el-dialog>
  </div>
</template>

<script>
import http, { showError } from '@/api/request'
import { PtFilterBar, PtTable, PtStatusTag, PtEmpty } from '@/components/pt'
// 字典单一来源（B1/第二批）：BOM 状态/形态/视图对照 BomService 状态机与 E-17/E-18；校验级别 R34 已核实
import { VERIFY_LEVEL, dictLabel, dictOptions } from '@/dicts/common'
import { BOM_STATUS, BOM_FORM, BOM_VIEW } from '@/dicts/plm'

export default {
  name: 'BomsPage',
  components: { PtFilterBar, PtTable, PtStatusTag, PtEmpty },
  data() {
    return {
      filterFields: [
        { prop: 'form', label: '形态', type: 'select',
          options: dictOptions(BOM_FORM).map(o => ({ value: o.value, label: o.value + ' ' + o.label })) },
        { prop: 'view', label: '视图', type: 'select',
          options: dictOptions(BOM_VIEW).map(o => ({ value: o.value, label: o.value + ' ' + o.label })) },
        { prop: 'productLine', label: '产品线', type: 'select',
          options: ['LADDER', 'CLIMBER', 'CLIMB', 'RAIL', 'CCTV', 'FIRE', 'COVER', 'OTHER'].map(v => ({ value: v, label: v })) }
      ],
      columns: [
        { prop: 'bomNo', label: 'BOM 编号', minWidth: 220 },
        { prop: 'bomForm', label: '形态', width: 90 },
        { prop: 'bomView', label: '视图', width: 80 },
        { prop: 'productModel', label: '型号', width: 120 },
        { prop: 'version', label: '版本', width: 70 },
        { prop: 'isCurrent', label: '现行', width: 70 },
        { prop: 'status', label: '状态', width: 96 }
      ],
      BOM_STATUS, BOM_FORM, VERIFY_LEVEL,
      records: [], total: 0, loading: false,
      query: { pageNum: 1, pageSize: 20, form: '', view: '', productLine: '' },
      page: { pageNum: 1, pageSize: 20 },
      dialog: false, form: {},
      lineDialog: false, lines: [], lineForm: {}, lineTarget: null, issues: [], materials: [],
      ecoDialog: false, ecoForm: {}, impactConfirmed: false, ecoTarget: null,
      ecns: [], ecnsLoading: false, ecnStatus: ''
    }
  },
  mounted() {
    this.load()
    this.loadMaterials()
    this.loadEcns()
  },
  methods: {
    dictLabel,
    onPage(p) { this.query.pageNum = p.pageNum; this.query.pageSize = p.pageSize; this.load() },
    onFilter() { this.query.pageNum = 1; this.page.pageNum = 1; this.load() },
    viewsFor(form) {
      if (form === 'C') {
        return [{ value: 'EBOM', label: 'EBOM 工程物料清单' }, { value: 'SBOM', label: 'SBOM 设备档案' }]
      }
      return [{ value: 'EBOM', label: 'EBOM 设计' }, { value: 'MBOM', label: 'MBOM 制造' }, { value: 'SBOM', label: 'SBOM 服务' }]
    },
    load() {
      this.loading = true
      http.get('/plm/bom', { params: this.query }).then(body => {
        this.records = (body.data && body.data.records) || []
        this.total = Number((body.data && body.data.total) || 0) || 0
      }).catch(showError).finally(() => { this.loading = false })
    },
    loadMaterials() {
      http.get('/mdm/materials', { params: { pageNum: 1, pageSize: 100 } }).then(body => {
        this.materials = (body.data && body.data.records) || []
      }).catch(() => {})
    },
    openCreate() {
      this.form = {}
      this.dialog = true
    },
    save() {
      if (!this.form.bomForm || !this.form.bomView || !this.form.productLine || !this.form.productModel) {
        this.$message.warning('形态/视图/产品线/型号必填')
        return
      }
      if (this.form.bomForm === 'C' && this.form.bomView === 'MBOM') {
        this.$message.warning('C 类 MBOM 不适用（BR-PLM-07）')
        return
      }
      http.post('/plm/bom', this.form).then(() => {
        this.$message.success('BOM 已创建')
        this.dialog = false
        this.load()
      }).catch(showError)
    },
    addLine(row) {
      this.lineTarget = row
      this.lineForm = { qtyPerUnit: 1 }
      this.issues = []
      this.lineDialog = true
      http.get(`/plm/bom/${row.id}/lines`).then(body => { this.lines = body.data || [] }).catch(() => {})
    },
    /** 列表"13 条校验"入口（原按钮引用的 validate(row) 方法缺失，点击即抛错——本次按既有端点补齐实现） */
    validate(row) {
      this.lineTarget = row
      this.issues = []
      this.lineDialog = true
      http.get(`/plm/bom/${row.id}/validate`).then(body => {
        this.issues = body.data || []
        if (this.issues.length === 0) this.$message.success('13 条校验全部通过')
      }).catch(showError)
    },
    saveLine() {
      if (!this.lineForm.materialId || !this.lineForm.lineNo || !this.lineForm.unit) {
        this.$message.warning('物料/层级/单位必填')
        return
      }
      http.post(`/plm/bom/${this.lineTarget.id}/lines`, this.lineForm).then(() => {
        this.$message.success('已加行')
        http.get(`/plm/bom/${this.lineTarget.id}/lines`).then(body => { this.lines = body.data || [] })
      }).catch(showError)
    },
    removeLine(row) {
      http.delete(`/plm/bom/lines/${row.id}`).then(() => {
        this.$message.success('已软删（BR-PLM-06）')
        http.get(`/plm/bom/${this.lineTarget.id}/lines`).then(body => { this.lines = body.data || [] })
      }).catch(showError)
    },
    runValidate() {
      http.get(`/plm/bom/${this.lineTarget.id}/validate`).then(body => {
        this.issues = body.data || []
        if (this.issues.length === 0) {
          this.$message.success('13 条校验全部通过')
        }
      }).catch(showError)
    },
    doRelease() {
      http.post(`/plm/bom/${this.lineTarget.id}/release`).then(body => {
        this.$message.success(`已发布（${body.data.bomNo}），警告 ${body.data.warnings} 条`)
        this.lineDialog = false
        this.load()
      }).catch(showError)
    },
    convert(row) {
      http.post(`/plm/bom/${row.id}/convert?targetView=SBOM`).then(body => {
        this.$message.success('已生成 SBOM（受控件口径，A-17）')
        this.load()
      }).catch(showError)
    },
    derive(row) {
      this.$prompt('输入项目档案 id（从主数据页复制）', '派生项目 BOM', { inputPattern: /^\d+$/ })
        .then(({ value }) => http.post(`/plm/bom/${row.id}/derive?mdProjectId=${value}`))
        .then(() => {
          this.$message.success('已派生（差异 0 处，只允许改量/删行/加项目专用行）')
          this.load()
        }).catch(e => { if (e !== 'cancel') showError(e) })
    },
    ecn(row) {
      this.ecoTarget = row
      this.ecoForm = {}
      this.impactConfirmed = false
      this.ecoDialog = true
    },
    saveEco() {
      if (!this.ecoForm.changeType || !this.ecoForm.changeReason) {
        this.$message.warning('变更类型与原因必填')
        return
      }
      http.post(`/plm/bom/${this.ecoTarget.id}/ecn`,
        { ...this.ecoForm, impactConfirmed: this.impactConfirmed ? 1 : 0 }).then(body => {
        this.$message.success(`ECN 已提交（${body.data.changeNo || '编号见列表'}）`)
        this.ecoDialog = false
        this.loadEcns()
      }).catch(showError)
    },
    loadEcns() {
      this.ecnsLoading = true
      http.get('/plm/ecn', { params: { status: this.ecnStatus || undefined } }).then(body => {
        this.ecns = body.data || []
      }).catch(showError).finally(() => { this.ecnsLoading = false })
    },
    decideEcn(row, approved) {
      const action = approved ? '批准发布' : '驳回'
      this.$confirm(`确认${action} ${row.changeNo}？` + (approved ? '将生成新版本并置为现行，旧版转 OBSOLETE。' : ''), 'ECN 审批', {
        confirmButtonText: action, cancelButtonText: '取消', type: approved ? 'warning' : 'info'
      }).then(() => {
        http.post(`/plm/ecn/${row.id}/publish`, { approved }).then(body => {
          this.$message.success(approved ? `已发布新版本 ${body.data.newVersion}（新 BOM #${body.data.newBomId}）` : '已驳回')
          this.loadEcns()
          this.load()
        }).catch(showError)
      }).catch(() => {})
    }
  }
}
</script>

<style scoped>
.not-applicable { color: var(--warn-ink); font-size: 12px; margin-top: 4px; }
.issues { max-height: 160px; overflow: auto; font-size: 12px; color: var(--ink-2); }
.issues div { margin-bottom: 4px; }
.ecn-act + .ecn-act { margin-left: 8px; }
</style>
