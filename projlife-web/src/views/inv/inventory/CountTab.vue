<template>
  <div>
    <div class="pl-toolbar">
      <el-button v-permission="'inv:count:manage'" size="small" type="primary" icon="el-icon-plus" @click="countDialog = true">新建盘点单</el-button>
      <el-button v-permission="'inv:count:manage'" size="mini" icon="el-icon-cpu" :loading="attrLoading"
                 :disabled="!countId || !countLines.length" @click="aiAttrib">AI 差异归因</el-button>
    </div>
    <el-table :data="countLines" v-loading="countLoading" size="small">
      <el-table-column prop="id" label="行ID" width="70" />
      <el-table-column prop="materialId" label="物料" width="90" />
      <el-table-column prop="bookQty" label="账面" width="100" />
      <el-table-column prop="actualQty" label="实盘" width="100" />
      <el-table-column prop="diffQty" label="差异" width="100">
        <template slot-scope="{ row }">
          <span v-if="row.diffQty !== null" :style="{ color: Number(row.diffQty) < 0 ? 'var(--danger)' : 'var(--ok)' }">{{ row.diffQty }}</span>
          <span v-else class="muted">未盘</span>
        </template>
      </el-table-column>
      <el-table-column prop="cause" label="归因(E-37)" width="160" />
    </el-table>
    <div class="pl-toolbar" style="margin-top: 8px">
      <el-button v-permission="'inv:count:manage'" size="mini" :disabled="!countId" @click="startCount">开始盘点</el-button>
      <el-button v-permission="'inv:count:manage'" size="mini" type="warning" :disabled="!countId" @click="reviewCount">复核生成差异单</el-button>
    </div>

    <!-- SPRINT-ORPHAN1：差异单台账（此前复核生成后无查询/审批入口） -->
    <h4 class="inv-sub">差异单（A-31 分级：&lt;1 万 L1 / &lt;10 万 L2 / 其余 L3；R11 审 L1，R10/R15 审 L2/L3）</h4>
    <div class="pl-toolbar" style="margin-bottom: 6px">
      <el-select v-model="diffFilter" size="mini" style="width: 120px" clearable placeholder="审批状态" @change="loadDiffs">
        <el-option value="pending" label="待审批" /><el-option value="approved" label="已审批" />
      </el-select>
      <el-button size="mini" icon="el-icon-refresh" @click="loadDiffs">刷新</el-button>
    </div>
    <el-table :data="diffList" v-loading="diffLoading" size="small" border>
      <el-table-column prop="id" label="ID" width="60" />
      <el-table-column prop="diffNo" label="差异单号" width="150" />
      <el-table-column prop="countId" label="盘点单" width="80" />
      <el-table-column prop="materialId" label="物料" width="90" />
      <el-table-column prop="bookQty" label="账面" width="90" />
      <el-table-column prop="actualQty" label="实盘" width="90" />
      <el-table-column prop="diffQty" label="差异" width="90">
        <template slot-scope="{ row }">
          <span :style="{ color: Number(row.diffQty) < 0 ? 'var(--danger)' : 'var(--ok)' }">{{ row.diffQty }}</span>
        </template>
      </el-table-column>
      <el-table-column prop="diffAmount" label="差异金额" width="100" align="right" />
      <el-table-column prop="cause" label="归因(E-37)" width="150" />
      <el-table-column prop="approvalLevel" label="级别" width="70">
        <template slot-scope="{ row }"><el-tag size="mini">{{ row.approvalLevel }}</el-tag></template>
      </el-table-column>
      <el-table-column label="状态" width="90">
        <template slot-scope="{ row }">
          <el-tag v-if="row.approvedAt" size="mini" type="success">已闭环</el-tag>
          <el-tag v-else size="mini" type="danger">待审批</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="110" fixed="right">
        <template slot-scope="{ row }">
          <el-button v-if="!row.approvedAt" size="mini" type="text" class="inv-act"
                     v-permission="'inv:count:manage'" @click="approveDiff(row)">批{{ row.approvalLevel }}</el-button>
          <span v-else class="pl-empty-val">—</span>
        </template>
      </el-table-column>
    </el-table>

    <!-- 盘点弹窗 -->
    <el-dialog title="新建盘点单（CT 编号，A/B/C/FULL）" :visible.sync="countDialog" width="560px">
      <el-form label-width="90px" size="small">
        <el-form-item label="类型" required>
          <el-select v-model="countForm.countType" style="width: 100%">
            <el-option value="A" label="A 类" /><el-option value="B" label="B 类" />
            <el-option value="C" label="C 类" /><el-option value="FULL" label="全面 FULL" />
          </el-select>
        </el-form-item>
        <el-form-item label="盘点行" required>
          <el-table :data="countFormLines" size="mini">
            <el-table-column width="90"><template slot-scope="{ row }"><el-input v-model.trim="row.materialId" size="mini" placeholder="物料ID" /></template></el-table-column>
            <el-table-column width="100"><template slot-scope="{ row }"><el-input v-model.trim="row.bookQty" size="mini" placeholder="账面量" /></template></el-table-column>
            <el-table-column width="50"><template slot-scope="{ $index }"><el-button type="text" size="mini" icon="el-icon-delete" @click="countFormLines.splice($index, 1)" /></template></el-table-column>
          </el-table>
          <el-button type="text" size="mini" icon="el-icon-plus" @click="countFormLines.push({})">加行</el-button>
        </el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="countDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="createCount">创建</el-button>
      </div>
    </el-dialog>

    <!-- 录入实盘 -->
    <el-dialog title="录入实盘（无归因不调账 E-37）" :visible.sync="entryDialog" width="520px">
      <el-table :data="entryLines" size="mini">
        <el-table-column prop="id" label="行" width="60" />
        <el-table-column prop="materialId" label="物料" width="80" />
        <el-table-column width="110"><template slot-scope="{ row }"><el-input v-model.trim="row.actualQty" size="mini" placeholder="实盘量" /></template></el-table-column>
        <el-table-column>
          <template slot-scope="{ row }">
            <el-select v-model="row.cause" size="mini" placeholder="归因" clearable style="width: 100%">
              <el-option v-for="c in causes" :key="c" :value="c" :label="dictLabel(CHECK_CAUSE, c)" />
            </el-select>
          </template>
        </el-table-column>
      </el-table>
      <div slot="footer">
        <el-button size="small" @click="entryDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="saveEntry">保存录入</el-button>
      </div>
    </el-dialog>
  </div>
</template>

<script>
import http from '@/api/request'
import { CHECK_CAUSE } from '@/dicts/common'
import { showError } from '@/api/request'

const CAUSES = ['DOC_LAG', 'REPLENISH_UNBOOKED', 'MIX_ENTITY', 'PICK_ERROR', 'LOST', 'MEASURE']

export default {
  name: 'InvCountTab',
  data() {
    return {
      causes: CAUSES,
      countId: null, countLines: [], countLoading: false,
      countDialog: false, countForm: { countType: 'A' }, countFormLines: [{}],
      entryDialog: false, entryLines: [],
      diffList: [], diffLoading: false, diffFilter: '',
      attrLoading: false, attribResult: null
    }
  },
  mounted() {
    this.loadDiffs()
  },
  methods: {
    createCount() {
      const lines = this.countFormLines.filter(l => l.materialId && l.bookQty)
        .map(l => ({ materialId: l.materialId, bookQty: l.bookQty }))
      if (lines.length === 0) {
        this.$message.warning('至少一行盘点范围')
        return
      }
      http.post('/inv/counts', { count: this.countForm, lines }).then(body => {
        this.countId = body.data.id
        this.$message.success('盘点单已创建 ' + body.data.countNo)
        this.countDialog = false
        this.loadCountLines()
      }).catch(showError)
    },
    loadCountLines() {
      if (!this.countId) return
      this.countLoading = true
      http.get(`/inv/counts/${this.countId}/lines`).then(body => {
        this.countLines = body.data || []
      }).catch(showError).finally(() => { this.countLoading = false })
    },
    startCount() {
      http.post(`/inv/counts/${this.countId}/start`).then(() => {
        this.$message.success('盘点已开始')
        this.entryLines = this.countLines.map(l => ({ ...l }))
        this.entryDialog = true
      }).catch(showError)
    },
    saveEntry() {
      const actuals = this.entryLines
        .filter(l => l.actualQty !== undefined && l.actualQty !== null && l.actualQty !== '')
        .map(l => ({ id: l.id, actualQty: l.actualQty, cause: l.cause }))
      http.post(`/inv/counts/${this.countId}/entry`, actuals).then(body => {
        this.$message.success('已录入 ' + body.data + ' 行')
        this.entryDialog = false
        this.loadCountLines()
      }).catch(showError)
    },
    reviewCount() {
      http.post(`/inv/counts/${this.countId}/review`).then(body => {
        const diffs = body.data || []
        this.$notify.success({ title: '复核完成', message: '生成差异单 ' + diffs.length + ' 张（无归因不调账已校验）' })
        this.loadDiffs()
      }).catch(showError)
    },
    loadDiffs() {
      this.diffLoading = true
      const params = this.diffFilter ? { approved: this.diffFilter === 'approved' } : {}
      http.get('/inv/counts/diffs', { params }).then(body => {
        this.diffList = body.data || []
      }).catch(showError).finally(() => { this.diffLoading = false })
    },
    approveDiff(row) {
      this.$confirm(`确认按 ${row.approvalLevel} 审批差异单 ${row.diffNo}？通过即闭环调账`, '差异审批', {
        confirmButtonText: '通过', cancelButtonText: '取消', type: 'warning'
      }).then(() => {
        http.post(`/inv/counts/diffs/${row.id}/approve`, { level: row.approvalLevel }).then(() => {
          this.$message.success('差异单已审批闭环')
          this.loadDiffs()
        }).catch(showError)
      }).catch(() => {})
    },
    /** AGT-10：差异行（账面/实盘/差异）→ AI 归因（L2-6 第五批） */
    aiAttrib() {
      const rows = (this.countLines || []).filter(r => r.diffQty !== null && Number(r.diffQty) !== 0)
      if (!rows.length) {
        this.$message.warning('当前盘点单无差异行')
        return
      }
      this.attrLoading = true
      http.post('/ai/count-attrib', {
        lines: rows.map(r => ({ materialId: r.materialId, bookQty: r.bookQty, actualQty: r.actualQty, diff: r.diffQty }))
      }).then(body => {
        this.attrLoading = false
        if (body.data.status === 'SUCCESS') {
          const data = body.data.data || {}
          try { this.attribResult = JSON.parse(data.text) } catch (e) { this.attribResult = data }
        } else {
          this.$message.warning('AI 归因降级：' + (body.data.reason || '引擎不可用'))
        }
      }).catch(showError)
    }
  }
}
</script>

<style scoped>
.inv-sub { margin: 16px 0 8px; font-size: 14px; color: var(--ink); }
.inv-act { color: var(--pri-500, #1F7B8C); font-weight: 600; }
.inv-act:hover { color: var(--pri-700, #155E6C); }
.muted { color: var(--ink-3); font-size: 12px; }
</style>
