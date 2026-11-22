<template>
  <div>
    <div class="pl-toolbar">
      <el-input v-model="matQuery.keyword" size="small" placeholder="名称/规格" style="width: 180px" clearable @keyup.enter.native="loadMaterials" />
      <el-button size="small" icon="el-icon-search" @click="loadMaterials">查询</el-button>
      <div class="spacer"></div>
      <el-button v-permission="'mdm:material:create'" size="small" type="primary" icon="el-icon-plus" @click="openMatDialog">新建物料</el-button>
      <el-button v-permission="'mdm:material:edit'" size="small" icon="el-icon-cpu" :loading="cluster.running"
                 @click="startCluster">AI 查重聚类</el-button>
      <span v-if="cluster.running" class="muted">
        {{ cluster.phase }}：{{ cluster.processed }}/{{ cluster.total }} · 已出候选组 {{ cluster.groups }}
      </span>
    </div>
    <el-table :data="materials" v-loading="matLoading" size="small">
      <el-table-column prop="materialCode" label="物料编码" width="130" />
      <el-table-column prop="materialName" label="名称" min-width="160" show-overflow-tooltip />
      <el-table-column prop="spec" label="规格" min-width="120" show-overflow-tooltip />
      <el-table-column prop="category" label="类别" width="90" />
      <el-table-column prop="unit" label="单位" width="70" />
      <el-table-column prop="costPrice" label="成本价" width="110" align="right">
        <template slot-scope="{ row }">
          <!-- BR-06/A-07：服务端置 null（无价格权限）→ 前端渲染 *** -->
          <span>{{ row.costPrice === null || row.costPrice === undefined ? '***' : row.costPrice }}</span>
        </template>
      </el-table-column>
    </el-table>
    <p class="muted" style="margin: 6px 0 0">编码规则（C{4位} 客户 / 物料编码 / 单位 E-20 受控 8 种）由服务端强校验；同名同规格重复会命中三重查重。新建前可用"AI 相似候选"前置查重。AI 聚类产出候选合并组（AGT-03），人工确认后走旧码映射流程。</p>

    <!-- AGT-03 聚类候选（SEC-R28 合并：dev 7a59b9c 移植进拆分子组件） -->
    <el-table v-if="clusterCandidates.length" :data="clusterCandidates" size="mini" style="margin-top:8px">
      <el-table-column prop="id" label="#" width="60" />
      <el-table-column label="候选组成员" min-width="300">
        <template slot-scope="{ row }">{{ parseNames(row.member_names) }}</template>
      </el-table-column>
      <el-table-column prop="reason" label="判定依据" min-width="180" />
      <el-table-column prop="confidence" label="置信度" width="80" />
      <el-table-column label="状态" width="90">
        <template slot-scope="{ row }">
          <el-tag size="mini" :type="row.status === 'CONFIRMED' ? 'success' : row.status === 'REJECTED' ? 'danger' : 'info'">
            {{ dictLabel(CLUSTER_STATUS, row.status) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="130">
        <template slot-scope="{ row }">
          <template v-if="row.status === 'NEW'">
            <el-button type="text" size="mini" @click="decide(row, true)">确认</el-button>
            <el-button type="text" size="mini" class="danger-ink" @click="decide(row, false)">驳回</el-button>
          </template>
          <span v-else class="muted">{{ row.remark || '已处理' }}</span>
        </template>
      </el-table-column>
    </el-table>

    <!-- 新建物料弹窗（含 AGT-06 录入端前置查重） -->
    <el-dialog title="新建物料" :visible.sync="matDialog" width="480px">
      <el-form ref="matFormBox" :model="matForm" :rules="matRules" label-width="100px" size="small">
        <el-form-item label="名称" prop="materialName" required>
          <el-input v-model.trim="matForm.materialName">
            <el-button slot="append" icon="el-icon-search" :loading="simLoading" @click="aiSimMatch">AI 相似候选</el-button>
          </el-input>
        </el-form-item>
        <el-form-item label="规格"><el-input v-model.trim="matForm.spec" /></el-form-item>
        <el-form-item label="详细描述"><el-input v-model="matForm.description" type="textarea" :rows="2" placeholder="物料详细信息" /></el-form-item>
        <el-form-item label="类别" prop="category" required>
          <el-select v-model="matForm.category" style="width: 100%">
            <el-option value="STD" label="标准件" /><el-option value="FAB" label="钣金件" /><el-option value="PURCHASE" label="外购" /><el-option value="ASSY" label="组装" />
          </el-select>
        </el-form-item>
        <el-form-item label="计量单位" prop="unit" required>
          <el-select v-model="matForm.unit" style="width: 100%">
            <el-option v-for="u in units" :key="u" :value="u" :label="dictLabel(UNIT_E20, u)" />
          </el-select>
        </el-form-item>
      </el-form>
      <el-alert v-if="simMatches.length" type="warning" :closable="true" style="margin-bottom:8px"
                title="AI 发现相似物料（疑似一物多码，建议复用）">
        <div v-for="m in simMatches" :key="m.id">· [{{ m.id }}] {{ m.name }} {{ m.spec }}（相似度 {{ m.score }}）</div>
      </el-alert>
      <div slot="footer">
        <el-button size="small" @click="matDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="createMaterial">创建</el-button>
      </div>
    </el-dialog>
  </div>
</template>

<script>
import http from '@/api/request'
import { CLUSTER_STATUS, UNIT_E20 } from '@/dicts/common'
import { showError } from '@/api/request'

/** E-20 受控计量单位 8 种（FR-PLM-15 同口径） */
const UNITS = ['PCS', 'M', 'M2', 'KG', 'T', 'L', 'SET', 'ROOT']

export default {
  name: 'MdmMaterialsTab',
  data() {
    return {
      matQuery: { keyword: '' },
      materials: [], matLoading: false,
      matDialog: false, matForm: {},
      matRules: {
        materialName: [{ required: true, message: '请输入物料名称', trigger: 'blur' }],
        category: [{ required: true, message: '请选择类别', trigger: 'change' }],
        unit: [{ required: true, message: '请选择计量单位（E-20 受控 8 种）', trigger: 'change' }]
      },
      units: UNITS,
      simLoading: false, simMatches: [],
      cluster: { running: false, phase: 'IDLE', processed: 0, total: 0, groups: 0 },
      clusterCandidates: []
    }
  },
  mounted() {
    this.loadMaterials()
    this.loadCandidates()
  },
  methods: {
    loadMaterials() {
      this.matLoading = true
      const params = { pageNum: 1, pageSize: 50 }
      if (this.matQuery.keyword) params.keyword = this.matQuery.keyword
      http.get('/mdm/materials', { params }).then(body => {
        this.materials = (body.data && body.data.records) || []
      }).catch(showError).finally(() => { this.matLoading = false })
    },
    openMatDialog() {
      this.matDialog = true
      this.simMatches = []
    },
    parseNames(json) {
      try { return JSON.parse(json).join(' ｜ ') } catch (e) { return json }
    },
    startCluster() {
      // AGT-03：全量查重聚类（MdmAiClusterService 异步批处理，40 条/批）
      http.post('/mdm-ai/cluster/start').then(() => {
        this.$message.success('聚类任务已启动（每批 40 条，全量约需数分钟）')
        this.pollCluster()
      }).catch(showError)
    },
    pollCluster() {
      const timer = setInterval(() => {
        http.get('/mdm-ai/cluster/status').then(body => {
          this.cluster = body.data
          if (!body.data.running) {
            clearInterval(timer)
            this.loadCandidates()
            if (body.data.phase === 'DONE') this.$message.success('聚类完成，候选组 ' + body.data.groups + ' 个')
          }
        }).catch(() => clearInterval(timer))
      }, 4000)
    },
    loadCandidates() {
      http.get('/mdm-ai/cluster/candidates').then(body => { this.clusterCandidates = body.data }).catch(showError)
    },
    decide(row, confirmed) {
      this.$prompt(confirmed ? '确认合并依据留痕（可留备注）' : '驳回原因', '人工确认', { inputValue: '' }).then(({ value }) => {
        http.post('/mdm-ai/cluster/candidates/' + row.id + '/decide', { confirmed, remark: value }).then(() => {
          this.$message.success(confirmed ? '已确认（合并走旧码映射流程）' : '已驳回')
          this.loadCandidates()
        }).catch(showError)
      }).catch(() => {})
    },
    aiSimMatch() {
      // AGT-06：录入端前置查重（样本服务端自取 md_material 前 100 条）
      if (!this.matForm.materialName || this.matForm.materialName.length < 2) {
        this.$message.warning('先输入物料名称')
        return
      }
      this.simLoading = true
      http.post('/ai/material-match', {
        name: this.matForm.materialName, spec: this.matForm.spec || ''
      }).then(body => {
        this.simLoading = false
        if (body.data.status === 'SUCCESS') {
          const d = body.data.data || {}
          try { this.simMatches = JSON.parse(d.text).matches || [] } catch (e) { this.simMatches = d.matches || [] }
          if (!this.simMatches.length) this.$message.success('未发现相似物料，可安全新建')
        } else {
          this.$message.warning('AI 匹配降级：' + (body.data.reason || '引擎不可用'))
        }
      }).catch(showError)
    },
    createMaterial() {
      this.$refs.matFormBox.validate(valid => {
        if (!valid) return // 字段级错误落位（R22 表单迁移）
        http.post('/mdm/materials', this.matForm).then(body => {
          this.$message.success('物料已建档 id=' + body.data)
          this.matDialog = false
          this.matForm = {}
          this.loadMaterials()
        }).catch(showError)
      })
    }
  }
}
</script>

<style scoped>
.muted { color: var(--ink-3); font-size: 12px; }
</style>
