<template>
  <div class="pl-page">
    <el-card shadow="never">
      <!-- ① PtFilterBar 筛选（对齐 GET /api/v1/org/users：PageReq + UserPageQuery——
           SysUserMapper.selectUserPage 支持 keyword(username/real_name/user_code LIKE)/deptId(eq)/status(eq)） -->
      <pt-filter-bar :fields="filterFields" :model.sync="query" collapsed @search="onFilter" @reset="onFilter" />

      <!-- ②③④ PtTable：toolbar 操作 / 内置分页（PageReq 真分页，total 接 body.data.total）；
           操作列 编辑/冻结(解冻 confirm)/重置密码(prompt) 全保留，批量导入/导出入口保留 -->
      <pt-table :columns="columns" :data="records" :loading="loading" :total="total"
                :page.sync="page" @page-change="onPage"
                aria-label="用户清单" empty-type="no-data" empty-label="用户"
                empty-action-text="新增用户" @empty-action="openCreate">
        <template slot="toolbar">
          <el-button v-permission="'org:user:manage'" size="small" type="primary" icon="el-icon-plus" @click="openCreate">新增用户</el-button>
          <el-button v-permission="'org:user:manage'" size="small" @click="openImport">批量导入</el-button>
          <el-button v-permission="'org:user:manage'" size="small" @click="exportUsers">导出</el-button>
        </template>
        <template slot="cell-deptId" slot-scope="{ row }">{{ deptName(row.deptId) }}</template>
        <template slot="cell-roleNames" slot-scope="{ row }">{{ (row.roleNames || []).join('、') }}</template>
        <template slot="cell-status" slot-scope="{ row }">
          <!-- B1：用户状态字典（ACTIVE/FROZEN） -->
          <pt-status-tag :value="row.status" :dict="userStatusDict" />
        </template>
        <template slot="actions" slot-scope="{ row }">
          <el-button size="mini" type="text" @click.stop="openEdit(row)">编辑</el-button>
          <el-button size="mini" type="text" @click.stop="toggleFreeze(row)">{{ row.status === 'ACTIVE' ? '冻结' : '解冻' }}</el-button>
          <el-button size="mini" type="text" @click.stop="resetPwd(row)">重置密码</el-button>
        </template>
      </pt-table>
    </el-card>

    <!-- 新增/编辑（含角色分配多选，保留） -->
    <el-dialog :close-on-click-modal="false" :title="form.id ? '编辑用户' : '新增用户'" :visible.sync="dialog" width="560px">
      <el-form label-width="70px" size="small">
        <el-form-item label="工号" required>
          <el-input v-model.trim="form.userCode" :disabled="!!form.id" placeholder="如 E0101" />
        </el-form-item>
        <el-form-item label="登录名" required>
          <el-input v-model.trim="form.username" :disabled="!!form.id" />
        </el-form-item>
        <el-form-item label="姓名" required>
          <el-input v-model.trim="form.realName" />
        </el-form-item>
        <el-form-item v-if="!form.id" label="初始密码" required>
          <el-input v-model="form.password" type="password" show-password placeholder="至少 8 位，首登强制修改" />
        </el-form-item>
        <el-form-item label="手机号">
          <el-input v-model.trim="form.phone" />
        </el-form-item>
        <el-form-item label="部门" required>
          <el-select v-model="form.deptId" filterable style="width: 100%">
            <el-option v-for="d in flatDepts" :key="d.id" :value="d.id" :label="d.label" />
          </el-select>
        </el-form-item>
        <el-form-item label="岗位">
          <el-input v-model.trim="form.position" />
        </el-form-item>
        <el-form-item label="用户类型">
          <el-select v-model="form.userType" style="width: 100%">
            <el-option v-for="(label, code) in userTypes" :key="code" :value="code" :label="label" />
          </el-select>
        </el-form-item>
        <el-form-item label="角色">
          <el-select v-model="form.roleIds" multiple style="width: 100%">
            <el-option v-for="r in roles" :key="r.id" :value="r.id" :label="`${r.roleCode} ${r.roleName}`" />
          </el-select>
        </el-form-item>
      </el-form>
      <span slot="footer">
        <el-button size="small" @click="dialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="save">保存</el-button>
      </span>
    </el-dialog>

    <!-- 批量导入（S0-10：干跑 → 报告 → 确认提交） -->
    <el-dialog :close-on-click-modal="false" title="用户批量导入" :visible.sync="importDialog" width="640px">
      <el-alert type="info" :closable="false" style="margin-bottom: 12px"
                title="模板列：工号/登录名/姓名/手机号/部门编码/岗位/用户类型；先干跑校验，全部通过后正式提交" />
      <el-form size="small" inline>
        <el-form-item>
          <el-switch v-model="importDryRun" active-text="干跑校验" inactive-text="正式提交" />
        </el-form-item>
        <el-form-item>
          <input ref="fileInput" type="file" accept=".xlsx" />
        </el-form-item>
        <el-form-item>
          <el-button size="small" type="primary" @click="doImport">执行</el-button>
        </el-form-item>
      </el-form>
      <div v-if="importResult">
        <p>批次 {{ importResult.batchNo }} · 总 {{ importResult.totalRows }} · 成功 {{ importResult.successRows }} · 失败 {{ importResult.failRows }}</p>
        <el-table v-if="importResult.errors && importResult.errors.length" :data="importResult.errors" size="mini" max-height="240">
          <el-table-column prop="0" label="行号" width="70" />
          <el-table-column prop="1" label="错误明细" />
        </el-table>
      </div>
    </el-dialog>
  </div>
</template>

<script>
import { PtFilterBar, PtTable, PtStatusTag } from '@/components/pt'
// B1：状态字典单一来源（org user：ACTIVE/FROZEN，与 UserController.changeStatus 权威值一致）
import { USER_STATUS, dictOptions } from '@/dicts/common'
import http, { showError } from '@/api/request'

export default {
  name: 'UsersPage',
  components: { PtFilterBar, PtTable, PtStatusTag },
  data() {
    return {
      userStatusDict: USER_STATUS,
      // R44 列宽收紧：原合计 1167 > 表宽 1148，整表恒横滚 19px（固定操作列压住数据列）
      columns: [
        { prop: 'userCode', label: '工号', width: 84 },
        { prop: 'username', label: '登录名', minWidth: 140 },
        { prop: 'realName', label: '姓名', width: 104 },
        { prop: 'phone', label: '手机号', width: 118 },
        { prop: 'deptId', label: '部门', width: 120 },
        { prop: 'roleNames', label: '角色', minWidth: 140 },
        { prop: 'status', label: '状态', width: 88 },
        { prop: 'lastLoginAt', label: '最近登录', width: 156 }
      ],
      records: [],
      total: 0,
      loading: false,
      query: { pageNum: 1, pageSize: 20, keyword: '', deptId: '', status: '' },
      page: { pageNum: 1, pageSize: 20 },
      dialog: false,
      form: {},
      roles: [],
      deptTree: [],
      flatDepts: [],
      userTypes: { INTERNAL: '内部员工', SUPPLIER: '供应商人员', WORKER: '施工人员' },
      importDialog: false,
      importDryRun: true,
      importResult: null
    }
  },
  computed: {
    /** 部门下拉依赖异步加载的组织树，故为 computed */
    filterFields() {
      return [
        { prop: 'keyword', label: '姓名/登录名/工号' },
        { prop: 'deptId', label: '部门', type: 'select', options: this.flatDepts.map(d => ({ value: d.id, label: d.label })) },
        { prop: 'status', label: '状态', type: 'select', options: dictOptions(USER_STATUS) }
      ]
    }
  },
  mounted() {
    this.load()
    this.loadRoles()
    this.loadDepts()
  },
  methods: {
    onPage(p) { this.query.pageNum = p.pageNum; this.query.pageSize = p.pageSize; this.load() },
    onFilter() { this.query.pageNum = 1; this.page.pageNum = 1; this.load() },
    load() {
      this.loading = true
      // 空串不进 URL（deptId 为 Long，避免后端空串转换歧义；与 UserPageQuery 字段一一对应）
      const params = { pageNum: this.query.pageNum, pageSize: this.query.pageSize }
      if (this.query.keyword) params.keyword = this.query.keyword
      if (this.query.deptId) params.deptId = this.query.deptId
      if (this.query.status) params.status = this.query.status
      http.get('/org/users', { params }).then(body => {
        this.records = (body.data && body.data.records) || []
        this.total = (body.data && body.data.total) || 0
      }).catch(showError).finally(() => { this.loading = false })
    },
    loadRoles() {
      http.get('/org/roles').then(body => { this.roles = body.data || [] }).catch(() => {})
    },
    loadDepts() {
      http.get('/org/depts/tree').then(body => {
        this.deptTree = body.data || []
        this.flatDepts = []
        this.flatten(this.deptTree, '')
      }).catch(() => {})
    },
    flatten(nodes, prefix) {
      nodes.forEach(n => {
        const label = prefix + n.deptName
        this.flatDepts.push({ id: n.id, label })
        if (n.children && n.children.length) {
          this.flatten(n.children, label + ' / ')
        }
      })
    },
    deptName(deptId) {
      const dept = this.flatDepts.find(d => d.id === deptId)
      return dept ? dept.label.replace(/.*\/\s*/, '') : deptId
    },
    openCreate() {
      this.form = { userType: 'INTERNAL', roleIds: [] }
      this.dialog = true
    },
    openEdit(row) {
      this.form = { ...row, roleIds: row.roleIds || [] }
      this.dialog = true
    },
    save() {
      if (!this.form.userCode || !this.form.username || !this.form.realName || !this.form.deptId) {
        this.$message.warning('工号/登录名/姓名/部门为必填')
        return
      }
      const req = this.form.id
        ? http.put(`/org/users/${this.form.id}`, this.form)
        : http.post('/org/users', this.form)
      req.then(() => {
        this.$message.success('已保存')
        this.dialog = false
        this.load()
      }).catch(e => this.$showError(e))
    },
    toggleFreeze(row) {
      const freeze = row.status === 'ACTIVE'
      // M5 确认规范：后果 + 动词按钮
      this.$confirm(
        freeze
          ? `冻结后该用户将无法登录系统，直至解冻；进行中的待办保持不变。确认冻结 ${row.realName}（${row.username}）？`
          : `解冻后该用户恢复登录与审批权限。确认解冻 ${row.realName}（${row.username}）？`,
        freeze ? '冻结确认' : '解冻确认',
        { type: 'warning', confirmButtonText: freeze ? '冻结' : '解冻', cancelButtonText: '取消' }
      )
        .then(() => http.put(`/org/users/${row.id}/status`, { status: freeze ? 'FROZEN' : 'ACTIVE' }))
        .then(() => {
          this.$message.success(freeze ? '已冻结' : '已解冻')
          this.load()
        })
        .catch(e => { if (e !== 'cancel') this.$showError(e) })
    },
    resetPwd(row) {
      this.$prompt('输入新密码（至少 8 位，用户首登强制修改）', `重置密码：${row.realName}`, {
        inputType: 'password',
        inputPattern: /^.{8,64}$/,
        inputErrorMessage: '密码长度需在 8-64 位之间'
      }).then(({ value }) => {
        return http.put(`/org/users/${row.id}/password/reset`, { newPassword: value })
      }).then(() => {
        this.$message.success('已重置')
      }).catch(e => { if (e !== 'cancel') this.$showError(e) })
    },
    openImport() {
      this.importResult = null
      this.importDryRun = true
      this.importDialog = true
    },
    doImport() {
      const fileEl = this.$refs.fileInput
      if (!fileEl.files || !fileEl.files[0]) {
        this.$message.warning('请先选择 xlsx 文件')
        return
      }
      const formData = new FormData()
      formData.append('file', fileEl.files[0])
      formData.append('dryRun', this.importDryRun)
      http.post('/org/users/import', formData, { headers: { 'Content-Type': 'multipart/form-data' } })
        .then(body => {
          this.importResult = body.data
          if (!this.importDryRun) {
            this.$message.success('导入完成')
            this.load()
          }
        }).catch(e => this.$showError(e))
    },
    exportUsers() {
      http.post('/org/users/export', null, { responseType: 'blob' }).then(blob => {
        const url = URL.createObjectURL(blob)
        const a = document.createElement('a')
        a.href = url
        a.download = '用户清单.xlsx'
        a.click()
        URL.revokeObjectURL(url)
      }).catch(e => this.$showError(e))
    }
  }
}
</script>
