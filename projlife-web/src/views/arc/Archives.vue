<template>
  <div class="pl-page">
    <el-tabs v-model="tab">
      <el-tab-pane label="建档" name="archives">
        <!-- R44：页签内容区即一张卡（.pl-tab-body，规则在 protech-console.css §7） -->
        <div class="pl-tab-body">
          <div class="pl-toolbar">
            <el-button v-permission="'arc:manage'" size="small" type="primary" icon="el-icon-plus" @click="archDialog = true">建档（PRT 编号）</el-button>
          </div>
          <p class="muted">门类 E-41（HT 合同/TZ 图纸…）× 保管期限 E-42（P10/P30 永久）。</p>
        </div>
      </el-tab-pane>

      <el-tab-pane label="借阅归还" name="borrow">
        <!-- R44：页签内容区即一张卡（.pl-tab-body + .pl-tab-title，规则在 protech-console.css §7） -->
        <div class="pl-tab-body">
          <div class="pl-tab-title">借阅（在借档案不得重复借出/销毁）</div>
          <el-form inline size="small">
            <el-form-item label="档案ID"><el-input v-model.trim="borrowForm.archiveId" style="width: 90px" /></el-form-item>
            <el-form-item label="用途"><el-input v-model="borrowForm.purpose" style="width: 200px" /></el-form-item>
            <el-form-item label="应还日"><el-date-picker v-model="borrowForm.dueDate" type="date" value-format="yyyy-MM-dd" style="width: 130px" /></el-form-item>
            <el-form-item><el-button v-permission="'arc:manage'" size="small" type="primary" @click="borrow">借出</el-button></el-form-item>
          </el-form>
          <p class="muted">借出后可归还；应还日已过由逾期扫描置 OVERDUE（job）。</p>
          <!-- ① PtFilterBar 筛选（对齐 GET /api/v1/arc/borrows：Controller page 实参仅 status(eq) 可选；
               keyword 后端不支持，按"不造假"裁决不加）；借阅单状态只会出现 OUT/OVERDUE/RETURNED
               （借出置 OUT / 逾期 job 置 OVERDUE / 归还 CAS 置 RETURNED），IN/DESTROYED 属档案状态，
               选项自 ARC_STATUS 过滤；列表为全量 List，分页前端切片 -->
          <pt-filter-bar :fields="borrowFields" :model.sync="borrowQuery" collapsed @search="onBorrowFilter" @reset="onBorrowFilter" />
          <!-- ②③④ PtTable：归还（confirm）操作保留 -->
          <pt-table :columns="borrowColumns" :data="pagedBorrows" :loading="borrowsLoading" :total="borrows.length"
                    :page.sync="borrowPage" @page-change="onBorrowPage" style="margin-top: 8px"
                    aria-label="借阅单列表" empty-type="no-data" empty-label="借阅单">
            <template slot="cell-status" slot-scope="{ row }">
              <!-- B1：借阅/档案状态权威值 IN/OUT/OVERDUE/RETURNED/DESTROYED -->
              <pt-status-tag :value="row.status" :dict="arcStatusDict" />
            </template>
            <template slot="actions" slot-scope="{ row }">
              <el-button v-if="row.status === 'OUT' || row.status === 'OVERDUE'" size="mini" type="text" class="arc-return"
                         v-permission="'arc:manage'" @click.stop="giveBack(row)">归还</el-button>
              <span v-else class="pl-empty-val">—</span>
            </template>
          </pt-table>
        </div>
      </el-tab-pane>

      <el-tab-pane label="销毁移交" name="destroy">
        <!-- R44：一个 pane 两段内容（销毁 / 移交），共用一张卡，段间用 .pl-tab-title 分隔 -->
        <div class="pl-tab-body">
          <div class="pl-tab-title">销毁（鉴定意见必填 ARC-NO-APPRAISAL）</div>
          <el-form inline size="small">
            <el-form-item label="档案ID"><el-input v-model.trim="destroyForm.archiveIds" style="width: 120px" /></el-form-item>
            <el-form-item label="原因"><el-input v-model="destroyForm.reason" style="width: 160px" /></el-form-item>
            <el-form-item label="鉴定意见"><el-input v-model="destroyForm.appraisalOpinion" style="width: 220px" /></el-form-item>
            <el-form-item><el-button v-permission="'arc:manage'" size="small" type="danger" @click="destroy">销毁</el-button></el-form-item>
          </el-form>
          <div class="pl-tab-title">移交（YJ 编号，确认后归入接收部门）</div>
          <el-form inline size="small">
            <el-form-item label="档案ID"><el-input v-model.trim="transferForm.archiveIds" style="width: 120px" /></el-form-item>
            <el-form-item label="转入部门"><el-input v-model.trim="transferForm.toDept" style="width: 100px" /></el-form-item>
            <el-form-item><el-button v-permission="'arc:manage'" size="small" type="primary" @click="transfer">发起移交</el-button></el-form-item>
          </el-form>
        </div>
      </el-tab-pane>
    </el-tabs>

    <el-dialog :close-on-click-modal="false" title="档案建档" :visible.sync="archDialog" width="460px">
      <el-form label-width="70px" size="small">
        <el-form-item label="题名" required><el-input v-model="archForm.title" /></el-form-item>
        <el-form-item label="门类" required>
          <el-select v-model="archForm.category" style="width: 100%">
            <el-option value="HT" label="HT 合同" /><el-option value="TZ" label="TZ 图纸" /><el-option value="JG" label="JG 竣工" />
          </el-select>
        </el-form-item>
        <el-form-item label="保管期限" required>
          <el-select v-model="archForm.retention" style="width: 100%">
            <el-option value="P10" label="P10 十年" /><el-option value="P30" label="P30 三十年" /><el-option value="PERM" label="PERM 永久" />
          </el-select>
        </el-form-item>
        <el-form-item label="年度"><el-date-picker v-model="archYear" type="year" value-format="yyyy" style="width: 100%" /></el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="archDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="createArchive">建档</el-button>
      </div>
    </el-dialog>
  </div>
</template>

<script>
import http from '@/api/request'
import { showError } from '@/api/request'
import { PtFilterBar, PtTable, PtStatusTag } from '@/components/pt'
// B1：状态字典单一来源（ArcBorrow/ArcArchive 权威值）
import { ARC_STATUS } from '@/dicts/eng'
import { dictOptions } from '@/dicts/common'

export default {
  name: 'Archives',
  components: { PtFilterBar, PtTable, PtStatusTag },
  data() {
    return {
      tab: 'archives',
      arcStatusDict: ARC_STATUS,
      borrowColumns: [
        { prop: 'id', label: 'ID', width: 60 },
        { prop: 'borrowNo', label: '借阅单号', width: 150 },
        { prop: 'archiveId', label: '档案ID', width: 90 },
        { prop: 'borrowerId', label: '借阅人', width: 80 },
        { prop: 'purpose', label: '用途', minWidth: 150 },
        { prop: 'borrowDate', label: '借出日', width: 110 },
        { prop: 'dueDate', label: '应还日', width: 110 },
        { prop: 'status', label: '状态', width: 96 }
      ],
      borrowQuery: { status: '' },
      borrowPage: { pageNum: 1, pageSize: 20 },
      archDialog: false, archForm: {}, archYear: '2026',
      borrowForm: {}, destroyForm: {}, transferForm: {},
      borrows: [], borrowsLoading: false
    }
  },
  computed: {
    /** 借阅单只会取 OUT/OVERDUE/RETURNED（ArchiveService 借出/逾期 job/归还 CAS），选项自 ARC_STATUS 过滤 */
    borrowFields() {
      return [{
        prop: 'status', label: '状态', type: 'select',
        options: dictOptions(ARC_STATUS).filter(o => ['OUT', 'OVERDUE', 'RETURNED'].indexOf(o.value) !== -1)
      }]
    },
    pagedBorrows() {
      const s = (this.borrowPage.pageNum - 1) * this.borrowPage.pageSize
      return this.borrows.slice(s, s + this.borrowPage.pageSize)
    }
  },
  watch: {
    tab(val) { if (val === 'borrow') this.loadBorrows() }
  },
  methods: {
    onBorrowFilter() { this.borrowPage.pageNum = 1; this.loadBorrows() },
    onBorrowPage(p) { this.borrowPage = { pageNum: p.pageNum, pageSize: p.pageSize } },
    loadBorrows() {
      this.borrowsLoading = true
      http.get('/arc/borrows', { params: { status: this.borrowQuery.status || undefined } })
        .then(body => { this.borrows = body.data || [] })
        .catch(showError).finally(() => { this.borrowsLoading = false })
    },
    /** SPRINT-UID-R15：归还（POST /arc/borrows/{id}/return）——修复"借出后无归还按钮"断链 */
    giveBack(row) {
      this.$confirm(`归还借阅单 ${row.borrowNo}（档案 #${row.archiveId}）？归还后档案回 IN 可再借出。`, '归还确认', {
        type: 'warning', confirmButtonText: '归还', cancelButtonText: '取消'
      }).then(() => {
        http.post(`/arc/borrows/${row.id}/return`).then(() => {
          this.$message.success('已归还（档案置 IN）')
          this.loadBorrows()
        }).catch(showError)
      }).catch(() => {})
    },
    createArchive() {
      http.post('/arc/archives', { ...this.archForm, archiveYear: Number(this.archYear) }).then(body => {
        this.$message.success('档案已建 ' + body.data.archiveNo)
        this.archDialog = false
      }).catch(showError)
    },
    borrow() {
      http.post('/arc/borrows', {
        ...this.borrowForm,
        borrowerId: 1,
        borrowDate: new Date().toISOString().slice(0, 10)
      }).then(body => {
        this.$message.success('借出 ' + body.data.borrowNo)
      }).catch(showError)
    },
    destroy() {
      http.post('/arc/destroys', this.destroyForm).then(body => {
        this.$message.success('销毁单 ' + body.data.destroyNo + ' 已登记（档案置 DESTROYED）')
      }).catch(showError)
    },
    transfer() {
      http.post('/arc/transfers', {
        ...this.transferForm,
        fromDept: 12,
        transferor: 1,
        receiver: 4,
        transferDate: new Date().toISOString().slice(0, 10)
      }).then(body => {
        const id = body.data.id
        return http.post(`/arc/transfers/${id}/confirm`).then(() => {
          this.$message.success('移交 ' + body.data.transferNo + ' 已确认（档案归入接收部门）')
        })
      }).catch(showError)
    }
  }
}
</script>
<style scoped>
.muted { color: var(--ink-3); font-size: 13px; }
.arc-return { color: var(--pri-500, #1F7B8C); font-weight: 600; }
</style>
