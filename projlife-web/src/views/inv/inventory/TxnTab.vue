<template>
  <div>
    <div class="pl-toolbar">
      <el-button v-permission="'inv:scan'" size="small" type="primary" icon="el-icon-plus" @click="txnDialog = true">提交事务（T+ 幂等）</el-button>
      <el-button v-permission="'inv:count:manage'" size="small" icon="el-icon-refresh-right" @click="retryExceptions">重试异常事务</el-button>
      <el-button v-permission="'inv:count:manage'" size="small" type="warning" plain icon="el-icon-document-checked" @click="openReconcile">T+ 对账（FR-INV-41）</el-button>
    </div>
    <el-form inline size="small">
      <el-form-item label="法人"><el-input v-model="availQuery.legalEntityId" style="width: 90px" /></el-form-item>
      <el-form-item label="仓库"><el-input v-model="availQuery.warehouseCode" style="width: 110px" /></el-form-item>
      <el-form-item label="物料"><el-input v-model="availQuery.materialId" style="width: 90px" /></el-form-item>
      <el-form-item><el-button size="small" icon="el-icon-search" @click="loadAvailable">查可用量</el-button></el-form-item>
    </el-form>
    <el-descriptions v-if="available !== null" :column="3" size="small" border style="margin-bottom: 12px">
      <el-descriptions-item label="账面量">{{ available.bookQty }}</el-descriptions-item>
      <el-descriptions-item label="锁定量">{{ available.lockedQty }}</el-descriptions-item>
      <el-descriptions-item label="可用量"><b>{{ available.availableQty }}</b></el-descriptions-item>
    </el-descriptions>
    <p class="muted">事务经唯一幂等键提交，T+1 与财务对账（FR-INV-33~36）。</p>

    <!-- 事务弹窗 -->
    <el-dialog :close-on-click-modal="false" title="库存事务（幂等键必填）" :visible.sync="txnDialog" width="500px">
      <el-form label-width="110px" size="small">
        <el-form-item label="事务类型" required>
          <el-select v-model="txnForm.txnType" style="width: 100%">
            <el-option value="IN_PURCHASE" label="采购入库" /><el-option value="OUT_ISSUE" label="生产领料" />
            <el-option value="IN_RETURN" label="退料入库" /><el-option value="OUT_SALE" label="销售出库" />
          </el-select>
        </el-form-item>
        <el-form-item label="幂等键" required><el-input v-model.trim="txnForm.idempotencyKey" placeholder="唯一，重复提交幂等返回" /></el-form-item>
        <el-form-item label="法人ID" required><el-input v-model.trim="txnForm.legalEntityId" /></el-form-item>
        <el-form-item label="仓库编码" required><el-input v-model.trim="txnForm.warehouseCode" placeholder="如 WH01" /></el-form-item>
        <el-form-item label="物料ID" required><el-input v-model.trim="txnForm.materialId" /></el-form-item>
        <el-form-item label="数量" required><el-input v-model.trim="txnForm.qty" /></el-form-item>
        <el-form-item label="批次"><el-input v-model.trim="txnForm.batchNo" /></el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="txnDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="submitTxn">提交</el-button>
      </div>
    </el-dialog>

    <!-- T+ 对账弹窗（FR-INV-41 每日对账，SPRINT-UID-R18 接线） -->
    <el-dialog :close-on-click-modal="false" title="T+ 每日对账（FR-INV-41）" :visible.sync="recDialog" width="520px">
      <el-form label-width="100px" size="small">
        <el-form-item label="对账日" required>
          <el-date-picker v-model="recForm.date" type="date" value-format="yyyy-MM-dd" style="width: 100%" />
        </el-form-item>
        <el-form-item label="法人主体ID" required><el-input-number v-model="recForm.legalEntityId" :min="1" :controls="false" style="width: 100%" /></el-form-item>
      </el-form>
      <el-descriptions v-if="recResult" :column="2" size="small" border style="margin-top: 8px">
        <el-descriptions-item label="对账状态">
          <el-tag size="mini" :type="recResult.status === 'CLOSED' ? 'success' : 'danger'">{{ recResult.status === 'CLOSED' ? '已平账' : '有差异' }}</el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="差异金额(元)">{{ recResult.diffAmount }}</el-descriptions-item>
        <el-descriptions-item label="本地事务数">{{ recResult.localTxnCount }}</el-descriptions-item>
        <el-descriptions-item label="T+ 已同步">{{ recResult.tPlusTxnCount }}</el-descriptions-item>
        <el-descriptions-item label="差异数">{{ recResult.diffCount }}</el-descriptions-item>
        <el-descriptions-item label="说明">差异行可用「重试异常事务」修复后重跑</el-descriptions-item>
      </el-descriptions>
      <div slot="footer">
        <el-button size="small" @click="recDialog = false">关闭</el-button>
        <el-button size="small" type="primary" :loading="recLoading" @click="doReconcile">执行对账</el-button>
      </div>
    </el-dialog>
  </div>
</template>

<script>
import http from '@/api/request'
import { showError } from '@/api/request'

export default {
  name: 'InvTxnTab',
  data() {
    return {
      txnDialog: false, txnForm: { txnType: 'IN_PURCHASE' },
      availQuery: { legalEntityId: 1, warehouseCode: 'WH01', materialId: 1 },
      available: null,
      // SPRINT-UID-R18：T+ 对账
      recDialog: false, recLoading: false, recResult: null,
      recForm: { date: '', legalEntityId: 1 }
    }
  },
  methods: {
    submitTxn() {
      http.post('/inv/transactions', this.txnForm).then(body => {
        const d = body.data || {}
        this.$message.success('事务已受理 ' + (d.txnNo || d.id || ''))
        this.txnDialog = false
        this.$emit('txn-changed')
      }).catch(showError)
    },
    /** SPRINT-UID-R18：T+ 每日对账（FR-INV-41；job 每日 4:00 自动跑，此处手动触发） */
    openReconcile() {
      this.recResult = null
      this.recForm.date = new Date(Date.now() - 86400000).toISOString().slice(0, 10)
      this.recForm.legalEntityId = Number(this.availQuery.legalEntityId) || 1
      this.recDialog = true
    },
    doReconcile() {
      if (!this.recForm.date) { this.$message.warning('对账日必填'); return }
      this.recLoading = true
      http.post('/inv/reconcile', { date: this.recForm.date, legalEntityId: String(this.recForm.legalEntityId) })
        .then(body => {
          this.recResult = body.data || {}
        }).catch(showError).finally(() => { this.recLoading = false })
    },
    loadAvailable() {
      http.get('/inv/stock/available', { params: this.availQuery }).then(body => {
        this.available = body.data
      }).catch(showError)
    },
    retryExceptions() {
      http.post('/inv/transactions/retry-exceptions').then(body => {
        this.$message.success('已重试 ' + (body.data || 0) + ' 条')
      }).catch(showError)
    }
  }
}
</script>

<style scoped>
.muted { color: var(--ink-3); font-size: 12px; }
</style>
