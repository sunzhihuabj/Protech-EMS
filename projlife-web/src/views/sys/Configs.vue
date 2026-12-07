<template>
  <div class="pl-page">
    <el-card shadow="never" :body-style="{ padding: '16px' }">
      <!-- ① PtFilterBar 筛选（grep ConfigController：GET /api/v1/system/configs 仅支持 group
           （configGroup eq 精确过滤）——keyword/key 后端不存在，按"不造假"裁决不加；
           分组选项取自全量首载结果，与 ConfigService.list 排序一致） -->
      <pt-filter-bar :fields="filterFields" :model.sync="query" collapsed @search="onFilter" @reset="onFilter" />

      <!-- ②③④ PtTable：列表接口为全量 List（无 PageReq），total 接 records.length（CodeRules 同款约定）；
           行内编辑弹窗 + system:config:manage 权限保留 -->
      <pt-table :columns="columns" :data="configs" :loading="loading" :total="configs.length"
                aria-label="系统参数" empty-type="no-result" empty-label="系统参数"
                empty-action-text="清除筛选" @empty-action="clearFilter">
        <template slot="toolbar">
          <span class="pt-muted">系统参数（app.theme.default 由 R03 配置，03 册 §6A.1；变更已留审计）</span>
        </template>
        <template slot="actions" slot-scope="{ row }">
          <el-button v-permission="'system:config:manage'" size="mini" type="text" @click.stop="openEdit(row)">编辑</el-button>
        </template>
      </pt-table>
    </el-card>

    <el-dialog :close-on-click-modal="false" title="编辑参数" :visible.sync="dialog" width="480px">
      <el-form ref="cfgForm" :model="form" :rules="cfgRules" label-width="45px" size="small">
        <el-form-item label="键">
          <el-input :value="form.configKey" disabled />
        </el-form-item>
        <el-form-item label="值" prop="configValue" required>
          <el-input v-model.trim="form.configValue" />
        </el-form-item>
        <el-form-item label="说明">
          <el-input v-model="form.remark" />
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
import { PtFilterBar, PtTable } from '@/components/pt'

export default {
  name: 'ConfigsPage',
  components: { PtFilterBar, PtTable },
  data() {
    return {
      // R44：值/说明是 JSON 或长句，改为单元格内折行完整展示（原截成一行省略号）
      columns: [
        { prop: 'configGroup', label: '分组', width: 130 },
        { prop: 'configKey', label: '键', minWidth: 220 },
        { prop: 'configValue', label: '值', minWidth: 280, wrap: true },
        { prop: 'remark', label: '说明', minWidth: 220, wrap: true }
      ],
      // 全量首载缓存：仅用于派生分组下拉选项（group 过滤时选项不缩水）
      allConfigs: [],
      configs: [],
      loading: false,
      query: { group: '' },
      dialog: false,
      form: {},
      // M8 表单校验迁移：字段级 rules（原零校验直提）
      cfgRules: {
        configValue: [{ required: true, message: '请输入参数值', trigger: 'blur' }]
      }
    }
  },
  computed: {
    filterFields() {
      return [{ prop: 'group', label: '分组', type: 'select', options: this.groupOptions }]
    },
    groupOptions() {
      const seen = []
      this.allConfigs.forEach(c => {
        if (c.configGroup && seen.indexOf(c.configGroup) === -1) seen.push(c.configGroup)
      })
      return seen.map(g => ({ value: g, label: g }))
    }
  },
  mounted() {
    this.load()
  },
  methods: {
    onFilter() { this.load() },
    clearFilter() { this.query.group = ''; this.load() },
    load() {
      this.loading = true
      const params = {}
      if (this.query.group) params.group = this.query.group
      http.get('/system/configs', { params }).then(body => {
        const list = body.data || []
        this.configs = list
        if (!this.query.group) this.allConfigs = list
      }).catch(e => this.$showError(e)).finally(() => { this.loading = false })
    },
    openEdit(row) {
      this.form = { ...row }
      this.dialog = true
    },
    save() {
      this.$refs.cfgForm.validate(valid => {
        if (!valid) return
        http.put('/system/configs', this.form).then(() => {
          this.$message.success('已保存（配置变更已留审计）')
          this.dialog = false
          this.load()
        }).catch(e => this.$showError(e))
      })
    }
  }
}
</script>
