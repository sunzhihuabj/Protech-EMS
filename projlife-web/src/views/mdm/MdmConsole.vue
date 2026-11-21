<template>
  <div class="pl-page">
    <el-tabs v-model="tab" type="card">
      <el-tab-pane label="客户主体" name="customers">
        <div class="pl-toolbar">
          <el-button v-permission="'mdm:customer:create'" size="small" type="primary" icon="el-icon-plus" @click="custDialog = true">新建客户（C 编号）</el-button>
          <el-button size="small" icon="el-icon-refresh" @click="loadCustomers">刷新</el-button>
        </div>
        <pt-table :columns="custCols" :data="customers" :loading="custLoading"
                      :total="0" aria-label="客户主体台账" empty-type="no-data"
                      empty-label="客户" empty-action-text="新建客户" @empty-action="custDialog = true">
          <template slot="cell-status" slot-scope="{ row }">
            <pt-status-tag :value="row.status" :dict="'ACTIVE:启用,FROZEN:停用,PENDING:待激活'" />
          </template>
        </pt-table>
      </el-tab-pane>

      <el-tab-pane label="项目档案" name="projects">
        <el-table :data="mdProjects" v-loading="projLoading" size="small">
          <el-table-column prop="id" label="ID" width="60" />
          <el-table-column prop="projectCode" label="档案号" width="150" />
          <el-table-column prop="stdName" label="标准名" min-width="220" show-overflow-tooltip />
          <el-table-column prop="farmNameRaw" label="风场" width="150" show-overflow-tooltip />
          <el-table-column prop="phase" label="期次" width="70" />
          <el-table-column prop="setQty" label="台数" width="70" />
          <el-table-column prop="status" label="状态" width="130" />
        </el-table>
      </el-tab-pane>

      <el-tab-pane label="物料主数据" name="materials">
        <div class="pl-toolbar">
          <el-button v-permission="'mdm:material:create'" size="small" type="primary" icon="el-icon-plus" @click="matDialog = true">新建物料</el-button>
          <el-button v-permission="'mdm:material:edit'" size="small" icon="el-icon-cpu" :loading="cluster.running"
                     @click="startCluster">AI 查重聚类</el-button>
          <span v-if="cluster.running" class="muted">
            {{ cluster.phase }}：{{ cluster.processed }}/{{ cluster.total }} · 已出候选组 {{ cluster.groups }}
          </span>
        </div>
        <p class="muted">编码规则（C{4位} 客户 / 物料编码 / 单位 E-20 受控 8 种）由服务端强校验；同名同规格重复会命中三重查重。AI 聚类产出候选合并组（AGT-03），人工确认后走旧码映射流程。</p>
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
                {{ row.status === 'CONFIRMED' ? '已确认' : row.status === 'REJECTED' ? '已驳回' : '待确认' }}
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
      </el-tab-pane>
    </el-tabs>

    <el-dialog title="新建客户（FR-MDM-01）" :visible.sync="custDialog" width="500px">
      <el-form label-width="70px" size="small">
        <el-form-item label="规范全称" required><el-input v-model="custForm.customerName" placeholder="与营业执照一致" /></el-form-item>
        <el-form-item label="简称"><el-input v-model.trim="custForm.shortName" /></el-form-item>
        <el-form-item label="层级" required>
          <el-select v-model="custForm.level" style="width: 100%">
            <el-option value="GROUP" label="集团 GROUP" /><el-option value="REGION" label="区域 REGION" /><el-option value="PROJECT" label="项目公司 PROJECT" />
          </el-select>
        </el-form-item>
        <el-form-item label="类型" required>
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

    <el-dialog title="新建物料" :visible.sync="matDialog" width="480px">
      <el-form label-width="70px" size="small">
        <el-form-item label="名称" required>
          <el-input v-model.trim="matForm.materialName">
            <el-button slot="append" icon="el-icon-search" :loading="simLoading" @click="aiSimMatch">AI 相似候选</el-button>
          </el-input>
        </el-form-item>
        <el-form-item label="规格"><el-input v-model.trim="matForm.spec" /></el-form-item>
        <el-alert v-if="simMatches.length" type="warning" :closable="true" style="margin-bottom:8px"
                  title="AI 发现相似物料（疑似一物多码，建议复用）">
          <div v-for="m in simMatches" :key="m.id">· [{{ m.id }}] {{ m.name }} {{ m.spec }}（相似度 {{ m.score }}）</div>
        </el-alert>
        <el-form-item label="详细描述"><el-input v-model="matForm.description" type="textarea" :rows="2" placeholder="物料详细信息" /></el-form-item>
        <el-form-item label="类别" required>
          <el-select v-model="matForm.category" style="width: 100%">
            <el-option value="STD" label="标准件" /><el-option value="FAB" label="钣金件" /><el-option value="PURCHASE" label="外购" /><el-option value="ASSY" label="组装" />
          </el-select>
        </el-form-item>
        <el-form-item label="计量单位" required>
          <el-select v-model="matForm.unit" style="width: 100%">
            <el-option v-for="u in units" :key="u" :value="u" :label="u" />
          </el-select>
        </el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="matDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="createMaterial">创建</el-button>
      </div>
    </el-dialog>
  </div>
</template>

<script>
import http from '@/api/request'
import { showError } from '@/api/request'
import { PtTable, PtStatusTag } from '@/components/pt'

/** E-20 受控计量单位 8 种（FR-PLM-15 同口径） */
const UNITS = ['PCS', 'M', 'M2', 'KG', 'T', 'L', 'SET', 'ROOT']

export default {
  name: 'MdmConsole',
  components: { PtTable, PtStatusTag },
  data() {
    return {
      cluster: { running: false, phase: 'IDLE', processed: 0, total: 0, groups: 0 },
      clusterCandidates: [],
      simLoading: false, simMatches: [],
custCols: [
        { prop: 'customerCode', label: '编码', width: 100 },
        { prop: 'customerName', label: '规范全称', minWidth: 220 },
        { prop: 'shortName', label: '简称', width: 120 },
        { prop: 'level', label: '层级', width: 100 },
        { prop: 'customerType', label: '类型', width: 110 },
        { prop: 'levelAbc', label: '分级', width: 80 },
        { prop: 'status', label: '状态', width: 90 }
      ],
      tab: 'customers',
      units: UNITS,
      customers: [], custLoading: false, custDialog: false, custForm: {},
      mdProjects: [], projLoading: false,
      matDialog: false, matForm: {}
    }
  },
  mounted() {
    if (this.$store.state.menus && this.$store.state.menus.length) this.loadCandidates()
    this.loadCustomers()
    this.loadProjects()
  },
  methods: {
    async aiSimMatch() {
      // AGT-06：录入端前置查重（当前列表为样本；全量查重走 AI 查重聚类）
      if (!this.matForm.materialName || this.matForm.materialName.length < 2) {
        this.$message.warning('先输入物料名称')
        return
      }
      this.simLoading = true
      this.$http.post('/ai/material-match', {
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
    parseNames(json) {
      try { return JSON.parse(json).join(' ｜ ') } catch (e) { return json }
    },
    async startCluster() {
      try {
        this.$http.post('/mdm-ai/cluster/start').then(() => {
          this.$message.success('聚类任务已启动（每批 40 条，全量约需数分钟）')
          this.pollCluster()
        }).catch(showError)
      } catch (e) { showError(e) }
    },
    pollCluster() {
      const timer = setInterval(() => {
        this.$http.get('/mdm-ai/cluster/status').then(body => {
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
      this.$http.get('/mdm-ai/cluster/candidates').then(body => { this.clusterCandidates = body.data }).catch(showError)
    },
    decide(row, confirmed) {
      this.$prompt(confirmed ? '确认合并依据留痕（可留备注）' : '驳回原因', '人工确认', { inputValue: '' }).then(({ value }) => {
        this.$http.post('/mdm-ai/cluster/candidates/' + row.id + '/decide', { confirmed, remark: value }).then(() => {
          this.$message.success(confirmed ? '已确认（合并走旧码映射流程）' : '已驳回')
          this.loadCandidates()
        }).catch(showError)
      }).catch(() => {})
    },
    loadCustomers() {
      this.custLoading = true
      http.get('/crm/customers', { params: { pageNum: 1, pageSize: 50 } })
        .then(body => { this.customers = body.data.records || [] })
        .catch(showError).finally(() => { this.custLoading = false })
    },
    loadProjects() {
      this.projLoading = true
      http.get('/mdm/projects', { params: { pageNum: 1, pageSize: 50 } })
        .then(body => { this.mdProjects = body.data.records || [] })
        .catch(showError).finally(() => { this.projLoading = false })
    },
    createCustomer() {
      http.post('/mdm/customers', this.custForm).then(body => {
        this.$message.success('客户已建档 ' + (body.data.customerCode || body.data))
        this.custDialog = false
        this.loadCustomers()
      }).catch(showError)
    },
    createMaterial() {
      http.post('/mdm/materials', this.matForm).then(body => {
        this.$message.success('物料已建档 id=' + body.data)
        this.matDialog = false
      }).catch(showError)
    }
  }
}
</script>
