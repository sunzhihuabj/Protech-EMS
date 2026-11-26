<template>
  <div>
    <div class="pl-toolbar">
      <el-input v-model="custQuery.keyword" size="small" placeholder="名称/简称/编码" style="width: 180px" clearable @keyup.enter.native="loadCustomers" />
      <el-select v-model="custQuery.level" size="small" style="width: 130px" clearable placeholder="层级" @change="loadCustomers">
        <el-option value="GROUP" label="集团 GROUP" /><el-option value="REGION" label="区域 REGION" /><el-option value="PROJECT" label="项目公司 PROJECT" />
      </el-select>
      <el-button size="small" icon="el-icon-search" @click="loadCustomers">查询</el-button>
      <el-button v-permission="'mdm:customer:create'" size="small" type="primary" icon="el-icon-plus" @click="custDialog = true">新建客户（C 编号）</el-button>
      <el-button v-permission="'mdm:supplier:manage'" size="small" type="warning" plain icon="el-icon-office-building" @click="supDialog = true">供应商注册</el-button>
      <div class="spacer"></div>
      <!-- 归一检查器（FR-MDM-05：按任意名称解析主体） -->
      <el-input v-model="resolveName" size="small" placeholder="任意名称归一检查" style="width: 180px" clearable />
      <el-button size="small" v-permission="'mdm:customer:edit'" icon="el-icon-connection" @click="resolveCustomer">解析</el-button>
    </div>
    <el-alert v-if="resolveResult !== null" :title="resolveResult >= 0 ? '已解析到主体 #' + resolveResult + '（全称/简称/别名任一命中即归一）' : '未解析到匹配主体（请先登记别名/简称）'" :type="resolveResult >= 0 ? 'success' : 'warning'" :closable="true" show-icon style="margin-bottom: 8px" @close="resolveResult = null" />
    <!-- 集团分组汇总（mdm:customer:edit） -->
    <div v-if="groups.length" class="group-bar">
      <el-tag v-for="g in groups" :key="g.groupId" size="small" :type="g.isInternal === 1 ? 'success' : 'info'"
              class="group-tag" @click="custQuery.keyword = g.groupName; loadCustomers()">
        {{ g.groupName || ('集团#' + g.groupId) }} · 成员 {{ g.customerCount }}
      </el-tag>
    </div>
    <pt-table :columns="custCols" :data="customers" :loading="custLoading" :total="custTotal"
              :page.sync="custPage" @page-change="onCustPage"
              aria-label="客户主体台账" empty-type="no-data"
              empty-label="客户" empty-action-text="新建客户" @empty-action="custDialog = true">
      <template slot="cell-status" slot-scope="{ row }">
        <pt-status-tag :value="row.status" :dict="'ACTIVE:启用,FROZEN:停用,PENDING:待激活'" />
      </template>
      <template slot="actions" slot-scope="{ row }">
        <el-button v-permission="'mdm:customer:create'" size="mini" type="text" @click="openAlias(row)">别名</el-button>
        <el-button v-if="row.status === 'ACTIVE'" v-permission="'mdm:customer:edit'" size="mini" type="text" class="danger-text" @click="deactivateCustomer(row)">停用</el-button>
      </template>
    </pt-table>

    <!-- 新建客户弹窗 -->
    <el-dialog :close-on-click-modal="false" title="新建客户（FR-MDM-01）" :visible.sync="custDialog" width="500px">
      <el-form ref="custFormBox" :model="custForm" :rules="custRules" label-width="110px" size="small">
        <el-form-item label="规范全称" prop="customerName" required><el-input v-model="custForm.customerName" placeholder="与营业执照一致" /></el-form-item>
        <el-form-item label="简称"><el-input v-model.trim="custForm.shortName" /></el-form-item>
        <el-form-item label="层级" prop="level" required>
          <el-select v-model="custForm.level" style="width: 100%">
            <el-option value="GROUP" label="集团 GROUP" /><el-option value="REGION" label="区域 REGION" /><el-option value="PROJECT" label="项目公司 PROJECT" />
          </el-select>
        </el-form-item>
        <el-form-item label="类型" prop="customerType" required>
          <el-select v-model="custForm.customerType" style="width: 100%">
            <el-option value="OWNER" label="业主 OWNER" /><el-option value="OEM" label="主机厂 OEM" />
            <el-option value="RELATED" label="关联方 RELATED" /><el-option value="OTHER" label="其他 OTHER" />
          </el-select>
        </el-form-item>
        <el-form-item label="分级">
          <el-select v-model="custForm.levelAbc" style="width: 100%">
            <el-option value="A" /><el-option value="B" /><el-option value="C" />
          </el-select>
        </el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="custDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="createCustomer">创建</el-button>
      </div>
    </el-dialog>

    <!-- 客户别名弹窗 -->
    <el-dialog :close-on-click-modal="false" title="添加客户别名（归一解析依据）" :visible.sync="aliasDialog" width="420px">
      <div v-if="aliasTarget" class="muted" style="margin-bottom: 8px">{{ aliasTarget.customerCode }} · {{ aliasTarget.customerName }}</div>
      <el-form label-width="90px" size="small">
        <el-form-item label="别名" required><el-input v-model.trim="aliasForm.aliasName" placeholder="商务常用简称/项目现场叫法" /></el-form-item>
        <el-form-item label="别名类型">
          <el-select v-model="aliasForm.aliasType" style="width: 100%">
            <el-option value="SHORT" label="简称 SHORT" /><el-option value="FORMER" label="曾用名 FORMER" />
            <el-option value="SITE" label="现场叫法 SITE" /><el-option value="OTHER" label="其他 OTHER" />
          </el-select>
        </el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="aliasDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="saveAlias">保存</el-button>
      </div>
    </el-dialog>

    <!-- 供应商注册弹窗（md_supplier 建档；SCM 准入流程另行走 /scm/suppliers） -->
    <el-dialog :close-on-click-modal="false" title="供应商注册（md_supplier 建档）" :visible.sync="supDialog" width="420px">
      <el-form label-width="100px" size="small">
        <el-form-item label="供应商名称" required><el-input v-model.trim="supForm.name" /></el-form-item>
        <el-form-item label="统一社会信用代码"><el-input v-model.trim="supForm.creditCode" /></el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="supDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="registerSupplier">注册</el-button>
      </div>
    </el-dialog>
  </div>
</template>

<script>
import http from '@/api/request'
import { showError } from '@/api/request'
import { PtTable, PtStatusTag } from '@/components/pt'

export default {
  name: 'MdmCustomersTab',
  components: { PtTable, PtStatusTag },
  data() {
    return {
      custCols: [
        { prop: 'customerCode', label: '编码', width: 100 },
        { prop: 'customerName', label: '规范全称', minWidth: 220 },
        { prop: 'shortName', label: '简称', width: 120 },
        { prop: 'level', label: '层级', width: 100 },
        { prop: 'customerType', label: '类型', width: 110 },
        { prop: 'levelAbc', label: '分级', width: 80 },
        { prop: 'status', label: '状态', width: 90 }
      ],
      // 客户
      custQuery: { keyword: '', level: '' },
      customers: [], custLoading: false, custTotal: 0,
      custPage: { pageNum: 1, pageSize: 20 },
      custDialog: false, custForm: {},
      custRules: {
        customerName: [{ required: true, message: '请输入规范全称（与营业执照一致）', trigger: 'blur' }],
        level: [{ required: true, message: '请选择层级', trigger: 'change' }],
        customerType: [{ required: true, message: '请选择类型', trigger: 'change' }]
      },
      aliasDialog: false, aliasTarget: null, aliasForm: { aliasName: '', aliasType: 'SHORT' },
      resolveName: '', resolveResult: null,
      groups: [],
      supDialog: false, supForm: { name: '', creditCode: '' }
    }
  },
  mounted() {
    this.loadCustomers()
    this.loadGroups()
  },
  methods: {
    onCustPage(p) { this.custPage.pageNum = p.pageNum; this.custPage.pageSize = p.pageSize; this.loadCustomers() },

    /* ---------- 客户治理 ---------- */
    loadCustomers() {
      this.custLoading = true
      const params = { pageNum: this.custPage.pageNum, pageSize: this.custPage.pageSize }
      if (this.custQuery.keyword) params.keyword = this.custQuery.keyword
      if (this.custQuery.level) params.level = this.custQuery.level
      http.get('/mdm/customers', { params }).then(body => {
        this.customers = (body.data && body.data.records) || []
        this.custTotal = (body.data && body.data.total) || 0
      }).catch(showError).finally(() => { this.custLoading = false })
    },
    loadGroups() {
      http.get('/mdm/customers/groups').then(body => { this.groups = body.data || [] }).catch(() => { this.groups = [] })
    },
    resolveCustomer() {
      if (!this.resolveName) { this.$message.warning('输入要解析的名称'); return }
      http.get('/mdm/customers/resolve', { params: { name: this.resolveName } }).then(body => {
        this.resolveResult = (body.data === null || body.data === undefined) ? -1 : Number(body.data)
      }).catch(showError)
    },
    openAlias(row) {
      this.aliasTarget = row
      this.aliasForm = { aliasName: '', aliasType: 'SHORT' }
      this.aliasDialog = true
    },
    saveAlias() {
      if (!this.aliasForm.aliasName) { this.$message.warning('别名必填'); return }
      http.post('/mdm/customers/aliases', { customerId: this.aliasTarget.id, ...this.aliasForm }).then(() => {
        this.$message.success('别名已登记（resolve 归一即生效）')
        this.aliasDialog = false
      }).catch(showError)
    },
    deactivateCustomer(row) {
      this.$confirm(`停用客户 ${row.customerName}？停用后不可用于新签约。`, '客户停用', { type: 'warning' }).then(() => {
        http.post(`/mdm/customers/${row.id}/deactivate`).then(() => {
          this.$message.success('已停用')
          this.loadCustomers()
        }).catch(showError)
      }).catch(() => {})
    },
    registerSupplier() {
      if (!this.supForm.name) { this.$message.warning('供应商名称必填'); return }
      http.post('/mdm/suppliers-register', null, { params: this.supForm }).then(body => {
        this.$message.success('供应商已建档 id=' + body.data)
        this.supDialog = false
        this.supForm = { name: '', creditCode: '' }
      }).catch(showError)
    },
    createCustomer() {
      this.$refs.custFormBox.validate(valid => {
        if (!valid) return // 字段级错误落位（R22 表单迁移）
        http.post('/mdm/customers', this.custForm).then(body => {
          this.$message.success('客户已建档 ' + (body.data.customerCode || body.data))
          this.custDialog = false
          this.custForm = {}
          this.loadCustomers()
          this.loadGroups()
          // 通知兄弟 tab（项目向导/物料）刷新共享数据
          this.$emit('customers-changed')
        }).catch(showError)
      })
    }
  }
}
</script>

<style scoped>
.group-bar { margin-bottom: 8px; display: flex; flex-wrap: wrap; gap: 6px; }
.group-tag { cursor: pointer; }
.muted { color: var(--ink-3); font-size: 12px; }
.danger-text { color: var(--danger); }
</style>
