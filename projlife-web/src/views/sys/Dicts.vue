<template>
  <div class="pl-page">
    <el-row :gutter="16">
      <el-col :span="10">
        <el-card shadow="never" :body-style="{ padding: '16px' }">
          <div slot="header"><b>字典类型（E-01~E-42 为系统内置）</b></div>
          <!-- 筛选：grep DictController——types() 无任何查询参数（type_code/keyword 均不支持），
               按"不支持不加"不加 PtFilterBar。PtTable 行点击选中类型（原 highlight-current-row） -->
          <pt-table :columns="typeColumns" :data="types" :loading="loading" :total="types.length"
                    aria-label="字典类型" empty-type="no-data" empty-label="字典类型"
                    empty-action-text="新增字典类型" @empty-action="openCreateType" @row-click="selectType">
            <template slot="toolbar">
              <el-button v-permission="'org:dict:manage'" size="small" type="primary" icon="el-icon-plus" @click="openCreateType">新增</el-button>
            </template>
            <template slot="cell-isSystem" slot-scope="{ row }">
              <el-tag v-if="row.isSystem" size="mini" type="warning">系统</el-tag>
              <span v-else>—</span>
            </template>
            <template slot="actions" slot-scope="{ row }">
              <el-button size="mini" type="text" @click.stop="openEditType(row)">编辑</el-button>
              <el-button size="mini" type="text" class="danger" @click.stop="removeType(row)">删除</el-button>
            </template>
          </pt-table>
        </el-card>
      </el-col>
      <el-col :span="14">
        <el-card shadow="never" :body-style="{ padding: '16px' }">
          <div slot="header" class="pl-toolbar">
            <b>字典项{{ currentType ? `：${currentType.typeName}` : '' }}</b>
            <div class="spacer"></div>
            <el-button v-permission="'org:dict:manage'" size="mini" type="primary" :disabled="!currentType" @click="openCreateItem">新增项</el-button>
          </div>
          <div v-if="!currentType" class="empty">左侧选择一个字典类型</div>
          <!-- 筛选：GET /system/dicts/items 仅 typeId（由左侧选中类型决定），无 keyword 参数——不加 -->
          <pt-table v-else :columns="itemColumns" :data="items" :loading="itemsLoading" :total="items.length"
                    aria-label="字典项" empty-type="no-data" empty-label="字典项">
            <template slot="cell-status" slot-scope="{ row }">
              <!-- B1：字典项状态（E-02 common_status 值域） -->
              <pt-status-tag :value="row.status" :dict="statusDict" />
            </template>
            <template slot="actions" slot-scope="{ row }">
              <el-button size="mini" type="text" @click.stop="openEditItem(row)">编辑</el-button>
            </template>
          </pt-table>
        </el-card>
      </el-col>
    </el-row>

    <el-dialog :close-on-click-modal="false" :title="typeDialogIsEdit ? '编辑字典类型' : '新增字典类型'" :visible.sync="typeDialog" width="420px">
      <el-form label-width="45px" size="small">
        <el-form-item label="编码" required>
          <el-input v-model.trim="typeForm.typeCode" :disabled="typeDialogIsEdit" />
        </el-form-item>
        <el-form-item label="名称" required>
          <el-input v-model.trim="typeForm.typeName" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="typeForm.remark" />
        </el-form-item>
      </el-form>
      <span slot="footer">
        <el-button size="small" @click="typeDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="saveType">保存</el-button>
      </span>
    </el-dialog>

    <el-dialog :close-on-click-modal="false" :title="itemForm.id ? '编辑字典项' : '新增字典项'" :visible.sync="itemDialog" width="420px">
      <el-form label-width="50px" size="small">
        <el-form-item label="code" required>
          <el-input v-model.trim="itemForm.itemCode" placeholder="英文大写（系统内置项禁改）" />
        </el-form-item>
        <el-form-item label="名称" required>
          <el-input v-model.trim="itemForm.itemLabel" />
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="itemForm.sortNo" :min="0" />
        </el-form-item>
      </el-form>
      <span slot="footer">
        <el-button size="small" @click="itemDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="saveItem">保存</el-button>
      </span>
    </el-dialog>
  </div>
</template>

<script>
import http from '@/api/request'
import { PtTable, PtStatusTag } from '@/components/pt'
// B1：字典项状态（V3 种子 E-02 common_status 值域，DictService 默认 ACTIVE 已核实）
import { COMMON_STATUS } from '@/dicts/common'

export default {
  name: 'DictsPage',
  components: { PtTable, PtStatusTag },
  data() {
    return {
      statusDict: COMMON_STATUS,
      typeColumns: [
        { prop: 'typeCode', label: '编码', minWidth: 140 },
        { prop: 'typeName', label: '名称', minWidth: 130 },
        { prop: 'isSystem', label: '内置', width: 60 }
      ],
      itemColumns: [
        { prop: 'itemCode', label: 'code', minWidth: 140 },
        { prop: 'itemLabel', label: '名称', minWidth: 140 },
        { prop: 'sortNo', label: '排序', width: 70, type: 'num' },
        { prop: 'status', label: '状态', width: 80 }
      ],
      types: [],
      items: [],
      currentType: null,
      loading: false,
      itemsLoading: false,
      typeDialog: false,
      typeDialogIsEdit: false,
      typeForm: {},
      itemDialog: false,
      itemForm: {}
    }
  },
  mounted() {
    this.loadTypes()
  },
  methods: {
    loadTypes() {
      this.loading = true
      http.get('/system/dicts').then(body => { this.types = body.data || [] })
        .catch(e => this.$showError(e)).finally(() => { this.loading = false })
    },
    selectType(row) {
      this.currentType = row
      if (row) {
        this.itemsLoading = true
        http.get('/system/dicts/items', { params: { typeId: row.id } }).then(body => {
          this.items = body.data || []
        }).catch(e => this.$showError(e)).finally(() => { this.itemsLoading = false })
      } else {
        this.items = []
      }
    },
    openCreateType() {
      this.typeForm = {}
      this.typeDialogIsEdit = false
      this.typeDialog = true
    },
    openEditType(row) {
      this.typeForm = { ...row }
      this.typeDialogIsEdit = true
      this.typeDialog = true
    },
    saveType() {
      const req = this.typeDialogIsEdit
        ? http.put(`/system/dicts/types/${this.typeForm.id}`, this.typeForm)
        : http.post('/system/dicts/types', this.typeForm)
      req.then(() => {
        this.$message.success('已保存')
        this.typeDialog = false
        this.loadTypes()
      }).catch(e => this.$showError(e))
    },
    removeType(row) {
      // 前端守卫：系统内置枚举直接拦截（后端 DictService#deleteType blockCode=SYS-DICT-FROZEN）
      if (row.isSystem) {
        this.$message.warning('系统内置枚举不可删除（SYS-DICT-FROZEN）')
        return
      }
      // M5 确认规范：后果 + 不可逆说明 + 危险动词
      this.$confirm(`该字典类型及其下所有字典项将一并删除，删除后不可恢复。确认删除「${row.typeName}」？`, '删除确认',
        { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消', confirmButtonClass: 'el-button--danger' })
        .then(() => http.delete(`/system/dicts/types/${row.id}`))
        .then(() => {
          this.$message.success('已删除')
          this.loadTypes()
        }).catch(e => { if (e !== 'cancel') this.$showError(e) })
    },
    openCreateItem() {
      this.itemForm = { typeId: this.currentType.id, sortNo: 0 }
      this.itemDialog = true
    },
    openEditItem(row) {
      this.itemForm = { ...row }
      this.itemDialog = true
    },
    saveItem() {
      const req = this.itemForm.id
        ? http.put(`/system/dicts/items/${this.itemForm.id}`, this.itemForm)
        : http.post('/system/dicts/items', this.itemForm)
      req.then(() => {
        this.$message.success('已保存')
        this.itemDialog = false
        this.selectType(this.currentType)
      }).catch(e => this.$showError(e))
    }
  }
}
</script>

<style scoped>
.empty { color: var(--ink-4); text-align: center; padding: 32px 0; }
.danger { color: var(--danger); }
</style>
