<template>
  <div class="pl-page">
    <!-- R44：左台账右看板改 3:1（原 2:1 时台账卡只有 766 宽，表格必横滚、固定操作列压住数据列）；列宽同步收紧，1440 下整表不出横滚 -->
    <el-row :gutter="16">
      <el-col :span="18">
        <el-card shadow="never">
          <!-- ① PtFilterBar 筛选（筛选参数对齐后端 GET /api/v1/crm/opportunities：
               keyword(oppName like)/status/intentionLevel 均为 Controller page 实参，不造假） -->
          <pt-filter-bar :fields="filterFields" :model.sync="query" collapsed @search="onFilter" @reset="onFilter" />

          <!-- ②③④ PtTable：toolbar slot 操作 / 内置分页（page-change 回写 query 后 load） -->
          <pt-table :columns="columns" :data="records" :loading="loading" :total="total"
                :page.sync="page" @page-change="onPage"
                aria-label="商机台账" empty-type="no-result"
                empty-label="商机" empty-action-text="新建商机" @empty-action="openCreate"
                @row-click="openDetail">
            <template slot="toolbar">
              <el-button v-permission="'opportunity:create'" size="small" type="primary" icon="el-icon-plus" @click="openCreate">商机登记</el-button>
            </template>
            <template slot="cell-intentionLevel" slot-scope="{ value }">
              <pt-status-tag :value="value" :dict="levelDict" />
            </template>
            <template slot="cell-status" slot-scope="{ value }">
              <pt-status-tag :value="value" :dict="statusDict" />
            </template>
            <template slot="actions" slot-scope="{ row }">
              <el-button size="mini" type="text" @click.stop="openFollowup(row)">跟进</el-button>
              <el-button v-if="row.status === 'TRACKING'" size="mini" type="text" class="opp-win"
                         v-permission="'opportunity:convert'" @click.stop="convert(row)">赢单转合同</el-button>
              <el-button v-if="row.status === 'TRACKING'" size="mini" type="text" @click.stop="lose(row)">丢单</el-button>
              <el-button v-if="row.status === 'LOST'" size="mini" type="text" @click.stop="reopen(row)">重激活</el-button>
            </template>
          </pt-table>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="never">
          <!-- FR-CRM-13 -->
          <div slot="header"><b>销售漏斗</b></div>
          <div v-if="funnel" class="opp-funnel">
            <div class="opp-funnel-row"><span>跟踪中</span><b>{{ funnel.tracking }}</b><span class="opp-funnel-meta">金额 {{ funnel.trackingAmount }}</span></div>
            <div class="opp-funnel-row"><span>已成交</span><b>{{ funnel.won }}</b><span class="opp-funnel-meta">金额 {{ funnel.wonAmount }}</span></div>
            <div class="opp-funnel-row"><span>已关闭</span><b>{{ funnel.lost }}</b><span class="opp-funnel-meta">赢单率 {{ (funnel.winRate * 100).toFixed(1) }}%</span></div>
          </div>
        </el-card>
        <el-card shadow="never" style="margin-top: 16px">
          <div slot="header"><b>跟进时间线{{ current ? '：' + current.oppName : '' }}</b></div>
          <div v-if="followups.length === 0" class="pt-empty-line"><pt-icon name="clock" :size="16" />选择商机后查看跟进记录</div>
          <el-timeline>
            <el-timeline-item v-for="f in followups" :key="f.id" :timestamp="f.createdAt">
              {{ f.followType }}：{{ f.content }}
            </el-timeline-item>
          </el-timeline>
        </el-card>
      </el-col>
    </el-row>

    <el-dialog :close-on-click-modal="false" title="商机登记（FR-CRM-01）" :visible.sync="dialog" width="520px">
      <el-form label-width="100px" size="small">
        <el-form-item label="商机名称" required><el-input v-model.trim="form.oppName" /></el-form-item>
        <el-form-item label="客户主体" required>
          <el-select v-model="form.customerId" filterable style="width: 100%" placeholder="从主体库选择">
            <el-option v-for="c in customers" :key="c.id" :value="c.id" :label="c.customerName" />
          </el-select>
        </el-form-item>
        <el-form-item label="联系人"><el-input v-model.trim="form.contact" /></el-form-item>
        <el-form-item label="联系电话"><el-input v-model.trim="form.phone" /></el-form-item>
        <el-form-item label="需求简述"><el-input v-model="form.summary" type="textarea" :rows="2" /></el-form-item>
        <el-form-item label="意向等级">
          <el-select v-model="form.intentionLevel" style="width: 100%">
            <el-option v-for="o in levelOptions" :key="o.value" :value="o.value" :label="o.value + ' ' + o.label" />
          </el-select>
        </el-form-item>
        <el-form-item label="预计金额(元)"><el-input-number v-model="form.expectAmount" :min="0" style="width: 100%" /></el-form-item>
        <el-form-item label="预计签约日"><el-date-picker v-model="form.expectSignDate" type="date" value-format="yyyy-MM-dd" style="width: 100%" /></el-form-item>
        <el-form-item label="竞争对手"><el-input v-model.trim="form.competitor" /></el-form-item>
      </el-form>
      <span slot="footer">
        <el-button size="small" @click="dialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="save">保存</el-button>
      </span>
    </el-dialog>

    <el-dialog :close-on-click-modal="false" title="跟进记录（FR-CRM-03）" :visible.sync="followDialog" width="480px">
      <el-form label-width="60px" size="small">
        <el-form-item label="类型">
          <el-select v-model="followForm.followType" style="width: 100%">
            <el-option v-for="t in ['拜访', '电话', '邮件', '报价']" :key="t" :value="t" :label="t" />
          </el-select>
        </el-form-item>
        <el-form-item label="内容" required><el-input v-model="followForm.content" type="textarea" :rows="3" /></el-form-item>
        <el-form-item label="下一步"><el-input v-model.trim="followForm.nextAction" placeholder="下一步动作 + 日期" /></el-form-item>
      </el-form>
      <span slot="footer">
        <el-button size="small" @click="followDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="saveFollowup">保存</el-button>
      </span>
    </el-dialog>
  </div>
</template>

<script>
import http, { showError } from '@/api/request'
import { PtFilterBar, PtTable, PtStatusTag } from '@/components/pt'
// 字典单一来源（B1）：意向等级 H/M/L 来自 common，商机状态来自 crm（对照 OpportunityService 状态机）
import { INTENTION_LEVEL, dictOptions } from '@/dicts/common'
import { OPPORTUNITY_STATUS } from '@/dicts/crm'

export default {
  name: 'OpportunitiesPage',
  components: { PtFilterBar, PtTable, PtStatusTag },
  data() {
    return {
      filterFields: [
        { prop: 'keyword', label: '商机名称' },
        { prop: 'intentionLevel', label: '意向等级', type: 'select', options: dictOptions(INTENTION_LEVEL) },
        { prop: 'status', label: '状态', type: 'select', options: dictOptions(OPPORTUNITY_STATUS) }
      ],
      columns: [
        { prop: 'oppNo', label: '编号', width: 136 },
        { prop: 'oppName', label: '商机名称', minWidth: 140 },
        { prop: 'intentionLevel', label: '意向', width: 60 },
        { prop: 'expectAmount', label: '预计金额(元)', type: 'money', align: 'right', width: 112 },
        { prop: 'status', label: '状态', width: 80 },
        { prop: 'expectSignDate', label: '预计签约', width: 100 }
      ],
      statusDict: OPPORTUNITY_STATUS,
      levelDict: INTENTION_LEVEL,
      levelOptions: dictOptions(INTENTION_LEVEL),
      page: { pageNum: 1, pageSize: 20 },

      records: [], total: 0, loading: false,
      query: { pageNum: 1, pageSize: 20, keyword: '', intentionLevel: '', status: '' },
      dialog: false, form: {},
      followDialog: false, followForm: {}, current: null, followups: [],
      funnel: null, customers: []
    }
  },
  mounted() {
    this.load()
    this.loadFunnel()
    this.loadCustomers()
  },
  methods: {
    onPage(p) { this.query.pageNum = p.pageNum; this.query.pageSize = p.pageSize; this.load() },
    onFilter() { this.query.pageNum = 1; this.page.pageNum = 1; this.load() },
    /** 行点击下钻：加载该商机的跟进时间线到右侧面板（FR-CRM-03；修复原 openDetail 缺失的点击报错） */
    openDetail(row) {
      this.current = row
      http.get(`/crm/opportunities/${row.id}/followups`).then(body => {
        this.followups = body.data || []
      }).catch(() => {})
    },
    load() {
      this.loading = true
      http.get('/crm/opportunities', { params: this.query }).then(body => {
        this.records = (body.data && body.data.records) || []
        this.total = (body.data && body.data.total) || 0
      }).catch(showError).finally(() => { this.loading = false })
    },
    loadFunnel() {
      http.get('/crm/funnel').then(body => { this.funnel = body.data }).catch(() => {})
    },
    loadCustomers() {
      http.get('/mdm/customers', { params: { pageNum: 1, pageSize: 100 } }).then(body => {
        this.customers = (body.data && body.data.records) || []
      }).catch(() => {})
    },
    openCreate() {
      this.form = { intentionLevel: 'M' }
      this.dialog = true
    },
    save() {
      if (!this.form.oppName || !this.form.customerId) {
        this.$message.warning('商机名称与客户主体必填')
        return
      }
      http.post('/crm/opportunities', this.form).then(() => {
        this.$message.success('已登记（编号自动生成，状态跟踪中）')
        this.dialog = false
        this.load()
        this.loadFunnel()
      }).catch(showError)
    },
    openFollowup(row) {
      this.current = row
      this.followForm = { followType: '电话' }
      this.followDialog = true
      http.get(`/crm/opportunities/${row.id}/followups`).then(body => {
        this.followups = body.data || []
      }).catch(() => {})
    },
    saveFollowup() {
      if (!this.followForm.content) {
        this.$message.warning('跟进内容必填')
        return
      }
      http.post(`/crm/opportunities/${this.current.id}/followups`, this.followForm).then(() => {
        this.$message.success('已记录')
        http.get(`/crm/opportunities/${this.current.id}/followups`).then(body => { this.followups = body.data || [] })
      }).catch(showError)
    },
    lose(row) {
      this.$prompt('丢单原因（价格过高/竞对优势/预算取消/其他+说明）', `丢单：${row.oppName}`, {
        inputPattern: /^.{4,}$/, inputErrorMessage: '原因至少 4 个字'
      }).then(({ value }) => {
        return http.post(`/crm/opportunities/${row.id}/lose`, { lostReason: value })
      }).then(() => {
        this.$message.success('已关闭（商机不物理删除，BR-CRM-01）')
        this.load()
        this.loadFunnel()
      }).catch(e => { if (e !== 'cancel') showError(e) })
    },
    /** SPRINT-UID-R15：赢单转合同（FR-CRM-02 convert，TRACKING→WON 并关联合同）——修复"赢单后无入口"断链 */
    convert(row) {
      this.$prompt('输入已建档的合同 ID（合同台账列表首列）', `赢单转合同：${row.oppName}`, {
        inputPattern: /^\d+$/, inputErrorMessage: '请输入合同 ID（纯数字）',
        confirmButtonText: '确认赢单', cancelButtonText: '取消'
      }).then(({ value }) => {
        return http.post(`/crm/opportunities/${row.id}/convert`, { contractId: Number(value) })
      }).then(() => {
        this.$message.success('已赢单并关联合同（漏斗转入合同阶段）')
        this.load()
        this.loadFunnel()
      }).catch(e => { if (e !== 'cancel') showError(e) })
    },
    reopen(row) {
      http.post(`/crm/opportunities/${row.id}/reopen`).then(() => {
        this.$message.success('已重新激活为跟踪中')
        this.load()
        this.loadFunnel()
      }).catch(showError)
    }
  }
}
</script>

<style scoped>
/* 漏斗三行：阶段名 / 个数 / 金额或比率（数字等宽，纵向可对齐读） */
.opp-funnel-row {
  display: flex; align-items: baseline; gap: 8px; min-height: 34px; padding: 6px 0;
  border-bottom: 1px solid var(--line); font-size: var(--text-sm); color: var(--ink);
}
.opp-funnel-row:last-child { border-bottom: none; }
.opp-funnel-row b { font-size: var(--text-lg); font-weight: var(--fw-semibold); font-variant-numeric: tabular-nums; }
.opp-funnel-meta { margin-left: auto; font-size: var(--text-xs); color: var(--ink-3); font-variant-numeric: tabular-nums; }
.opp-win { color: var(--pri-500, #1F7B8C); font-weight: 600; }
.opp-win:hover { color: var(--pri-700, #155E6C); }
</style>
