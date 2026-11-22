<template>
  <div class="pl-page">
    <el-card shadow="never" :body-style="{ padding: '16px' }">
      <!-- ① PtFilterBar 筛选（筛选参数对齐后端 GET /api/v1/scm/orders：Controller page 实参仅
           PageReq(pageNum/pageSize)+status；keyword 后端不支持，按"不造假"裁决不加） -->
      <pt-filter-bar :fields="filterFields" :model.sync="query" collapsed @search="onFilter" @reset="onFilter" />

      <!-- ②③④ PtTable：toolbar slot 操作 / 内置分页（原页无分页、写死 pageSize=50——本次接 PageReq 真分页，
           total 接 body.data.total（R32 教训）；行点击下钻详情抽屉保留 -->
      <pt-table :columns="columns" :data="orders" :loading="loading" :total="total"
                :page.sync="page" @page-change="onPage" @row-click="showDetail"
                aria-label="采购订单台账" empty-type="no-data" empty-label="采购订单"
                empty-action-text="新建采购订单" @empty-action="dialog = true">
        <template slot="toolbar">
          <el-button v-permission="'scm:order:create'" size="small" type="primary" icon="el-icon-plus" @click="dialog = true">新建 PO</el-button>
        </template>
        <template slot="cell-supplierId" slot-scope="{ row }">
          <!-- B1：supplierId → 供应商名称（GET /scm/suppliers，无权限静默降级 ID:{id}） -->
          {{ supplierName(row.supplierId) }}
        </template>
        <template slot="cell-status" slot-scope="{ row }">
          <!-- B1：权威值修正——E-34 po_status（原 COMPLETED 判断与枚举原文直显均错误） -->
          <pt-status-tag :value="row.status" :dict="poStatusDict" />
        </template>
      </pt-table>
    </el-card>
    <el-drawer :visible.sync="detailDrawer" size="45%" :title="detail ? detail.poNo : 'PO 详情'">
      <div style="padding: 0 16px" v-if="detail">
        <el-descriptions :column="2" size="small" border>
          <el-descriptions-item label="PO 编号">{{ detail.poNo }}</el-descriptions-item>
          <el-descriptions-item label="状态"><pt-status-tag :value="detail.status" :dict="poStatusDict" /></el-descriptions-item>
          <!-- maskOrder 返回字段为 totalAmount（无 scm:order:view_price 时该键缺省=服务端脱敏），原 amount 字段后端从不返回 -->
          <el-descriptions-item label="金额">{{ detail.totalAmount }}</el-descriptions-item>
          <el-descriptions-item label="供应商">{{ supplierName(detail.supplierId) }}</el-descriptions-item>
        </el-descriptions>
        <div style="margin-top: 12px">
          <!-- R32：下发按钮状态门 DRAFT + scm:order:dispatch 权限，保持不变 -->
          <el-button v-if="detail.status === 'DRAFT'" v-permission="'scm:order:dispatch'" size="small" type="primary" @click="dispatch">下发订单</el-button>
        </div>
      </div>
    </el-drawer>
    <el-dialog title="新建采购订单" :visible.sync="dialog" width="440px">
      <el-form label-width="75px" size="small">
        <el-form-item label="项目ID" required><el-input v-model.trim="form.projectId" /></el-form-item>
        <el-form-item label="供应商ID" required><el-input v-model.trim="form.supplierId" /></el-form-item>
        <el-form-item label="金额"><el-input v-model.trim="form.amount" /></el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="dialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="create">创建</el-button>
      </div>
    </el-dialog>
  </div>
</template>
<script>
import http, { showError } from '@/api/request'
import { PtFilterBar, PtTable, PtStatusTag } from '@/components/pt'
import { dictOptions } from '@/dicts/common'
// B1：状态字典单一来源（E-34 po_status）
import { PO_STATUS } from '@/dicts/scm'

export default {
  name: 'PurchaseOrder',
  components: { PtFilterBar, PtTable, PtStatusTag },
  data() {
    return {
      filterFields: [
        { prop: 'status', label: '状态', type: 'select', options: dictOptions(PO_STATUS) }
      ],
      columns: [
        { prop: 'poNo', label: 'PO 编号', width: 170 },
        { prop: 'supplierId', label: '供应商', width: 150 },
        { prop: 'totalAmount', label: '金额(元)', type: 'money', align: 'right',
          masked: !this.$store.state.permissions.includes('scm:order:view_price') },
        { prop: 'status', label: '状态', width: 120 }
      ],
      poStatusDict: PO_STATUS,
      // B1：supplierId → 名称懒加载缓存（MdSupplier.supplierName）
      suppliers: [],
      orders: [], total: 0, loading: false,
      query: { pageNum: 1, pageSize: 20, status: '' },
      page: { pageNum: 1, pageSize: 20 },
      dialog: false, form: {}, detail: null, detailDrawer: false
    }
  },
  mounted() { this.load(); this.loadSuppliers() },
  methods: {
    onPage(p) { this.query.pageNum = p.pageNum; this.query.pageSize = p.pageSize; this.load() },
    onFilter() { this.query.pageNum = 1; this.page.pageNum = 1; this.load() },
    load() {
      this.loading = true
      http.get('/scm/orders', { params: this.query }).then(body => {
        this.orders = (body.data && body.data.records) || []
        this.total = (body.data && body.data.total) || 0
      }).catch(showError).finally(() => { this.loading = false })
    },
    /** B1：供应商列表懒加载（GET /scm/suppliers 需 scm:supplier:manage；无权限静默降级 ID:{id} 格式化） */
    loadSuppliers() {
      http.get('/scm/suppliers', { params: { pageNum: 1, pageSize: 200 } }).then(body => {
        this.suppliers = (body.data && body.data.records) || []
      }).catch(() => {})
    },
    supplierName(v) {
      if (v === null || v === undefined || v === '') return '—'
      const hit = this.suppliers.find(s => s.id === v)
      return hit && hit.supplierName ? hit.supplierName : 'ID:' + v
    },
    showDetail(row) {
      http.get(`/scm/orders/${row.id}`).then(body => { this.detail = body.data; this.detailDrawer = true }).catch(showError)
    },
    create() {
      http.post('/scm/orders', this.form).then(() => { this.$message.success('PO 已创建'); this.dialog = false; this.load() }).catch(showError)
    },
    dispatch() {
      http.post(`/scm/orders/${this.detail.id}/dispatch`).then(() => { this.$message.success('已下发'); this.load() }).catch(showError)
    }
  }
}
</script>
