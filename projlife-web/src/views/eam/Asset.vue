<template>
  <div class="pl-page">
    <el-card shadow="never" :body-style="{ padding: '16px' }">
      <!-- ① PtFilterBar 筛选（grep EamController：GET /api/v1/eam/assets 实参仅
           PageReq(pageNum/pageSize)+keyword（like assetName）；status 筛选后端不支持，按"不造假"不加） -->
      <pt-filter-bar :fields="filterFields" :model.sync="query" collapsed @search="onFilter" @reset="onFilter" />

      <!-- ②③④ PtTable：原页无分页、未传 PageReq（后端 PageReq 默认 1/20）——本次接 PageReq 真分页，
           total 接 body.data.total（R32 教训）；状态 PtStatusTag 字典化（E-02 通用状态：
           eam_asset.status VARCHAR(16) DEFAULT 'ACTIVE'，V9 种子核实，字典 @/dicts/common COMMON_STATUS 已有，
           常量 data 挂载——Vue2 模板不解析模块导入，R34/R35-3 教训）；
           登记设备/MTBF 操作全保留；空态内置 PtEmpty（禁裸文案） -->
      <pt-table :columns="columns" :data="assets" :loading="loading" :total="total"
                :page.sync="page" @page-change="onPage" aria-label="设备台账"
                empty-type="no-data" empty-label="设备" empty-action-text="登记设备" @empty-action="dialog = true">
        <template slot="toolbar">
          <el-button v-permission="'qms:inspect'" size="small" type="primary" icon="el-icon-plus" @click="dialog = true">登记设备</el-button>
        </template>
        <template slot="cell-status" slot-scope="{ row }">
          <pt-status-tag :value="row.status" :dict="assetStatusDict" />
        </template>
        <template slot="actions" slot-scope="{ row }">
          <el-button size="mini" type="text" @click="viewMtbf(row)">MTBF</el-button>
        </template>
      </pt-table>
    </el-card>
    <el-dialog :close-on-click-modal="false" title="登记设备" :visible.sync="dialog" width="440px">
      <el-form label-width="70px" size="small">
        <el-form-item label="设备名称" required><el-input v-model.trim="form.assetName" /></el-form-item>
        <el-form-item label="设备类型"><el-input v-model.trim="form.assetType" /></el-form-item>
        <el-form-item label="制造商"><el-input v-model.trim="form.manufacturer" /></el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="dialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="create">登记</el-button>
      </div>
    </el-dialog>
  </div>
</template>
<script>
import http, { showError } from '@/api/request'
import { PtFilterBar, PtTable, PtStatusTag } from '@/components/pt'
// B1：状态字典单一来源（E-02 通用状态 ACTIVE/FROZEN/PENDING，值域对照 V9 种子 eam_asset.status 核实）
import { COMMON_STATUS } from '@/dicts/common'

export default {
  name: 'EamAsset',
  components: { PtFilterBar, PtTable, PtStatusTag },
  data() {
    return {
      filterFields: [
        { prop: 'keyword', label: '设备名称' }
      ],
      columns: [
        { prop: 'assetCode', label: '设备编码', width: 140 },
        { prop: 'assetName', label: '设备名称', minWidth: 180 },
        { prop: 'assetType', label: '类型', width: 100 },
        { prop: 'manufacturer', label: '制造商', width: 140 },
        { prop: 'status', label: '状态', width: 96 }
      ],
      // Vue2 模板不解析模块导入：字典常量必须 data 挂载（R34/R35-3 静默失效教训）
      assetStatusDict: COMMON_STATUS,
      assets: [], total: 0, loading: false,
      query: { pageNum: 1, pageSize: 20, keyword: '' },
      page: { pageNum: 1, pageSize: 20 },
      dialog: false, form: {}
    }
  },
  mounted() { this.load() },
  methods: {
    onPage(p) { this.query.pageNum = p.pageNum; this.query.pageSize = p.pageSize; this.load() },
    onFilter() { this.query.pageNum = 1; this.page.pageNum = 1; this.load() },
    load() {
      this.loading = true
      http.get('/eam/assets', { params: this.query }).then(body => {
        this.assets = (body.data && body.data.records) || []
        this.total = (body.data && body.data.total) || 0
      }).catch(showError).finally(() => { this.loading = false })
    },
    create() {
      http.post('/eam/assets', this.form).then(() => { this.$message.success('设备已登记'); this.dialog = false; this.load() }).catch(showError)
    },
    viewMtbf(row) {
      http.get(`/qms/assets/${row.id}/mtbf`).then(body => {
        this.$notify.info({ title: 'MTBF', message: JSON.stringify(body.data) })
      }).catch(showError)
    }
  }
}
</script>
