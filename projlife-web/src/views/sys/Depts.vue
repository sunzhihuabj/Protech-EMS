<template>
  <div class="pl-page">
    <el-card shadow="never">
      <div class="pl-toolbar">
        <!-- R44：页面标题已由布局给出；这里只留计数（原写死的「14 部门树」改成按实际数据统计） -->
        <span class="pt-muted">部门树 · 共 {{ flatDepts.length }} 个部门</span>
        <div class="spacer"></div>
        <el-button v-permission="'org:dept:manage'" size="small" type="primary" icon="el-icon-plus" @click="openCreate()">新增部门</el-button>
      </div>
      <el-table :data="tree" v-loading="loading" size="small" row-key="id"
                :tree-props="{ children: 'children' }" default-expand-all>
        <el-table-column prop="deptName" label="部门" min-width="220" />
        <el-table-column prop="deptCode" label="编码" width="110" />
        <el-table-column prop="deptType" label="类型" width="100">
          <template slot-scope="{ row }">{{ dictLabel(DEPT_TYPE, row.deptType) }}</template>
        </el-table-column>
        <el-table-column label="链主" width="80">
          <template slot-scope="{ row }">
            <el-tag v-if="row.isChainMaster" size="mini" type="warning">链主</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="status" label="状态" width="90">
          <template slot-scope="{ row }">
            <pt-status-tag :value="row.status" :dict="statusDict" />
          </template>
        </el-table-column>
        <el-table-column label="操作" width="160">
          <template slot-scope="{ row }">
            <el-button size="mini" type="text" @click="openCreate(row)">添加子级</el-button>
            <el-button size="mini" type="text" @click="openEdit(row)">编辑</el-button>
            <el-button size="mini" type="text" class="danger" @click="remove(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-dialog :close-on-click-modal="false" :title="form.id ? '编辑部门' : '新增部门'" :visible.sync="dialog" width="480px">
      <el-form ref="deptForm" :model="form" :rules="deptRules" label-width="70px" size="small">
        <el-form-item label="部门编码" prop="deptCode" required>
          <el-input v-model.trim="form.deptCode" :disabled="!!form.id" />
        </el-form-item>
        <el-form-item label="部门名称" prop="deptName" required>
          <el-input v-model.trim="form.deptName" />
        </el-form-item>
        <el-form-item label="上级部门">
          <el-select v-model="form.parentId" clearable style="width: 100%">
            <el-option v-for="d in flatDepts" :key="d.id" :value="d.id" :label="d.label" />
          </el-select>
        </el-form-item>
        <el-form-item label="类型">
          <el-select v-model="form.deptType" style="width: 100%">
            <el-option v-for="o in dictOptions(DEPT_TYPE)" :key="o.value" :value="o.value" :label="o.label" />
          </el-select>
        </el-form-item>
      </el-form>
      <span slot="footer">
        <el-button size="small" @click="dialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="save">保存</el-button>
      </span>
    </el-dialog>
  </div>
</template>

<script>
import http from '@/api/request'
import { PtStatusTag } from '@/components/pt'
// B1：字典单一来源——部门类型（V2 种子）与通用状态（V3 种子 E-02 common_status，默认 ACTIVE 已核实）
import { COMMON_STATUS, DEPT_TYPE, dictOptions, dictLabel } from '@/dicts/common'

export default {
  name: 'DeptsPage',
  components: { PtStatusTag },
  data() {
    return {
      // Vue2 模板不解析模块导入：模板用到的字典常量/函数必须挂 data/methods（R34 静默失效教训）
      DEPT_TYPE,
      statusDict: COMMON_STATUS,
      tree: [],
      flatDepts: [],
      loading: false,
      dialog: false,
      form: {},
      // M8 表单校验迁移：字段级 rules 替代手工 if-toast
      deptRules: {
        deptCode: [
          { required: true, message: '请输入部门编码', trigger: 'blur' },
          { pattern: /^[A-Za-z0-9_-]{2,30}$/, message: '2-30 位字母/数字/下划线/连字符', trigger: 'blur' }
        ],
        deptName: [
          { required: true, message: '请输入部门名称', trigger: 'blur' },
          { min: 2, max: 40, message: '长度 2-40 字', trigger: 'blur' }
        ]
      }
    }
  },
  mounted() {
    this.load()
  },
  methods: {
    // 模板挂载（R34 教训）
    dictLabel, dictOptions,
    load() {
      this.loading = true
      http.get('/org/depts/tree').then(body => {
        this.tree = body.data || []
        this.flatDepts = []
        this.flatten(this.tree, '')
      }).catch(e => this.$showError(e)).finally(() => { this.loading = false })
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
    openCreate(parent) {
      this.form = { deptType: 'DEPT', parentId: parent ? parent.id : null }
      this.dialog = true
    },
    openEdit(row) {
      this.form = { ...row }
      this.dialog = true
    },
    save() {
      this.$refs.deptForm.validate(valid => {
        if (!valid) return
        const req = this.form.id
          ? http.put(`/org/depts/${this.form.id}`, this.form)
          : http.post('/org/depts', this.form)
        req.then(() => {
          this.$message.success('已保存')
          this.dialog = false
          this.load()
        }).catch(e => this.$showError(e))
      })
    },
    remove(row) {
      // M5 确认规范：后果 + 不可逆说明 + 危险动词
      this.$confirm(`删除后不可恢复；存在下级部门或有在职用户时将被拒绝。确认删除部门「${row.deptName}」？`, '删除确认',
        { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消', confirmButtonClass: 'el-button--danger' })
        .then(() => http.delete(`/org/depts/${row.id}`))
        .then(() => {
          this.$message.success('已删除')
          this.load()
        }).catch(e => { if (e !== 'cancel') this.$showError(e) })
    }
  }
}
</script>

<style scoped>
.danger { color: var(--danger); }
</style>
