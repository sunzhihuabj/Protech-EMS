<template>
  <div class="pl-page">
    <el-card shadow="never" :body-style="{ padding: '16px' }">
      <div class="pl-toolbar">
        <el-button v-permission="'scm:req:create'" size="small" type="primary" icon="el-icon-plus" @click="openCreate">新建采购需求</el-button>
      </div>
      <pt-table :columns="columns" :data="records" :loading="loading" :total="total"
                aria-label="采购需求台账" empty-type="no-data" empty-label="采购需求"
                empty-action-text="新建采购需求" @empty-action="openCreate">
        <template slot="cell-status" slot-scope="{ row }">
          <!-- B1：权威值修正——ScmService 状态机为 OPEN/MERGED/CLOSED，原 PENDING/ORDERED/CANCELLED 全错 -->
          <pt-status-tag :value="row.status || 'OPEN'" :dict="reqStatusDict" />
        </template>
      </pt-table>
    </el-card>
    <el-dialog :close-on-click-modal="false" title="新建采购需求（四来源：安全库存/MO 缺料/请购/手工）" :visible.sync="dialog" width="460px">
      <el-form ref="reqForm" :model="form" :rules="reqRules" label-width="70px" size="small">
        <el-form-item label="项目" prop="projectId" required>
          <el-select v-model="form.projectId" filterable style="width:100%">
            <el-option v-for="p in projects" :key="p.id" :value="p.id" :label="`${p.projectCode} ${p.stdName}`" />
          </el-select>
        </el-form-item>
        <el-form-item label="物料" prop="materialId" required>
          <el-select v-model="form.materialId" filterable style="width:100%">
            <el-option v-for="m in materials" :key="m.id" :value="m.id" :label="(m.materialCode || '') + ' ' + (m.materialName || '')" />
          </el-select>
        </el-form-item>
        <el-form-item label="数量" prop="qty" required><el-input v-model.trim="form.qty" /></el-form-item>
        <el-form-item label="需求日期"><el-date-picker v-model="form.needBy" type="date" value-format="yyyy-MM-dd" style="width:100%" /></el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="dialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="create">创建</el-button>
      </div>
    </el-dialog>
  </div>
</template>

<script>
import { PtTable, PtStatusTag } from '@/components/pt'
import http, { showError } from '@/api/request'
// B1：状态字典单一来源（后端权威值 OPEN/MERGED/CLOSED）
import { REQ_STATUS } from '@/dicts/scm'
export default {
  name: 'Requirement',
  components: { PtTable, PtStatusTag },
  data() {
    return {
      reqStatusDict: REQ_STATUS,
      columns: [
        { prop: 'requirementNo', label: '需求编号', width: 170 },
        { prop: 'projectId', label: '项目', width: 80 },
        { prop: 'materialId', label: '物料', width: 80 },
        { prop: 'qty', label: '数量', width: 90, align: 'right' },
        { prop: 'needBy', label: '需求日期', width: 112 },
        { prop: 'status', label: '状态', width: 100 }
      ],
      records: [], loading: false, dialog: false, form: {}, total: 0,
      projects: [], materials: [],
      reqRules: {
        projectId: [{ required: true, message: '请选择项目', trigger: 'change' }],
        materialId: [{ required: true, message: '请选择物料', trigger: 'change' }],
        qty: [{ required: true, message: '请输入数量', trigger: 'blur' }]
      }
    }
  },
  mounted() { this.load() },
  methods: {
    load() {
      this.loading = true
      http.get('/scm/requirements', { params: { pageNum: 1, pageSize: 50 } }).then(body => {
        this.records = body.data.records || body.data || []
        this.total = (body.data && body.data.total) || this.records.length
      }).catch(showError).finally(() => { this.loading = false })
    },
    /** M4 ID 清零：新建弹窗打开时懒加载主数据（接口同 PurchaseOrder） */
    openCreate() {
      this.dialog = true
      if (!this.projects.length) {
        http.get('/mdm/projects', { params: { pageNum: 1, pageSize: 100 } }).then(body => {
          this.projects = (body.data && body.data.records) || []
        }).catch(() => {})
      }
      if (!this.materials.length) {
        http.get('/mdm/materials', { params: { pageNum: 1, pageSize: 100 } }).then(body => {
          this.materials = (body.data && body.data.records) || []
        }).catch(() => {})
      }
    },
    create() {
      this.$refs.reqForm.validate(valid => {
        if (!valid) return
        http.post('/scm/requirements', this.form).then(() => {
          this.$message.success('采购需求已创建')
          this.dialog = false
          this.load()
        }).catch(showError)
      })
    }
  }
}
</script>
