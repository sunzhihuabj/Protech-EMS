<template>
  <!-- P5 单据详情七区（UID-03 §2.3，顺序固定禁止调换）：
       1 头部状态条 56 → 2 操作区 48 → 3 主体信息（左 16 列）→ 4 关联单据（右 8 列）
       → 5 附件（BR-07 只读水印件）→ 6 流转时间轴 → 7 审批记录（暂以操作留痕承载） -->
  <div class="pl-page">
    <!-- 1 头部状态条 -->
    <div class="pl-doc-head">
      <span class="pl-doc-no" aria-label="合同编号">{{ c.contractNo || '（未用印）' }}</span>
      <span class="pl-doc-name">{{ c.contractName }}</span>
      <pt-status-tag :value="c.status || 'DRAFT'" :dict="statusDict" />
      <span class="pl-doc-meta">版本 V1.0</span>
      <span class="spacer"></span>
      <span class="pl-doc-meta">更新 {{ c.updatedAt || '—' }}</span>
    </div>

    <!-- 2 操作区（主操作 1 + 次级 ≤4；状态导致只读按 §2.3(b)） -->
    <div class="pl-doc-actions">
      <template v-if="editable">
        <el-button v-permission="'contract:review:submit'" size="small" type="primary" @click="submitReview">提交评审</el-button>
      </template>
      <template v-else>
        <span class="pl-readonly-tip">{{ readonlyTip }}</span>
      </template>
      <el-button v-permission="'contract:seal'" size="small" :disabled="c.status !== 'REVIEWED'" @click="seal">用印登记</el-button>
      <el-button v-permission="'contract:confirm'" size="small" :disabled="c.status !== 'SIGNED'" @click="goFiling">建档备案</el-button>
      <el-button size="small" icon="el-icon-magic-stick" class="pt-ai-btn" @click="aiRisk">AI 风险</el-button>
      <el-button size="small" icon="el-icon-magic-stick" class="pt-ai-btn" :loading="aiSumLoading" @click="genAiSummary">AI 摘要</el-button>
      <div class="spacer"></div>
      <el-button size="small" icon="el-icon-back" @click="$router.push('/ct/contract')">返回台账</el-button>
    </div>
    <!-- BR-02 冻结整页态（§2.3(b)：顶部条 + 去补建档） -->
    <pt-block-alert v-if="c.invoiceFrozen" block-code="BR-02"
                    reason="开票已冻结：第 4 个工作日未完成建档" link="/ct/contract" link-text="查看冻结清单" />

    <el-row :gutter="16">
      <!-- 3 主体信息（左 16 列，语义分组） -->
      <el-col :span="16">
        <el-card shadow="never">
          <pt-form-section title="AI 要点摘要">
            <div v-if="aiSummary">
              <div style="font-size: 12px; color: var(--ink-2); margin-bottom: 6px">
                {{ aiSummary.engine === 'hermes' ? 'Hermes 生成' : '规则摘要（AI 降级）' }}
                <el-tag v-if="aiSummary.engine === 'hermes' && aiSummary.confidence !== null" size="mini" style="margin-left: 6px">conf {{ aiSummary.confidence }}</el-tag>
                <el-tag v-if="aiSummary.masked" size="mini" type="info" style="margin-left: 6px">商务条款已脱敏</el-tag>
              </div>
              <p style="margin: 0 0 8px; line-height: 1.7">{{ aiSummary.summary }}</p>
              <template v-if="aiSummary.highlights && aiSummary.highlights.length">
                <div v-for="(h, i) in aiSummary.highlights" :key="'dh' + i" style="font-size: 13px">· {{ h }}</div>
              </template>
            </div>
            <div v-else style="color: var(--ink-3); font-size: 13px">点击右上角「AI 摘要」生成要点概述（Hermes 生成；AI 不可用自动走规则摘要）</div>
          </pt-form-section>
          <pt-form-section title="基本信息">
            <el-descriptions :column="2" size="small" border>
              <el-descriptions-item label="合同性质">{{ dictLabel(natureDict, c.nature) || '—' }}</el-descriptions-item>
              <el-descriptions-item label="业务类型">{{ dictLabel(bizDict, c.businessType) || '—' }}</el-descriptions-item>
              <el-descriptions-item label="甲方">{{ c.partyA || '—' }}</el-descriptions-item>
              <el-descriptions-item label="乙方">{{ c.partyB || '—' }}</el-descriptions-item>
              <!-- B1：legalEntityId 后端暂无 /mdm/legal-entities 列表端点（MdmController 已核实），降级格式化 -->
              <!-- TODO(mdm): 列表端点就绪后在此接入我方主体名称映射，替换 ID:{id} 兜底 -->
              <el-descriptions-item label="法人主体">{{ legalEntityName(c.legalEntityId) }}</el-descriptions-item>
              <el-descriptions-item label="相对方">{{ counterpartyName(c.counterpartyId) }}</el-descriptions-item>
            </el-descriptions>
          </pt-form-section>
          <pt-form-section title="金额与付款">
            <el-descriptions :column="2" size="small" border>
              <el-descriptions-item label="金额(元)">
                <!-- BR-06/A-07：服务端 null → ***（--ink-2）；无值 → — -->
                <span v-if="c.amount === null || c.amount === undefined" class="pl-empty-val" aria-label="无数据">{{ priceMasked ? '***' : '—' }}</span>
                <span v-else class="pl-num">{{ Number(c.amount).toLocaleString('zh-CN', { minimumFractionDigits: 2 }) }}</span>
              </el-descriptions-item>
              <el-descriptions-item label="税率">{{ c.taxRate === null || c.taxRate === undefined ? (priceMasked ? '***' : '—') : (c.taxRate * 100).toFixed(2) + '%' }}</el-descriptions-item>
              <el-descriptions-item label="付款条件">{{ c.paymentTerms || '—' }}</el-descriptions-item>
              <el-descriptions-item label="币种">{{ c.currency || 'CNY' }}</el-descriptions-item>
            </el-descriptions>
          </pt-form-section>
          <pt-form-section title="交期">
            <el-descriptions :column="2" size="small" border>
              <el-descriptions-item label="签订日">{{ c.signDate || '—' }}</el-descriptions-item>
              <el-descriptions-item label="生效日">{{ c.effectiveDate || '—' }}</el-descriptions-item>
              <el-descriptions-item label="交付地址">{{ c.deliveryAddr || '—' }}</el-descriptions-item>
              <el-descriptions-item label="建档截止">{{ c.filingDeadline || '—' }}</el-descriptions-item>
            </el-descriptions>
          </pt-form-section>
        </el-card>
      </el-col>

      <!-- 4 关联单据 + 5 附件（右 8 列；1366 下移到主体下方全宽由栅格自动承载） -->
      <el-col :span="8">
        <el-card shadow="never" style="margin-bottom: 16px">
          <div slot="header"><b>关联单据</b></div>
          <div class="rel-group"><b class="rel-title">关联项目（{{ related.projects.length }}）</b>
            <div v-if="!related.projects.length" class="muted">未创建</div>
            <div v-for="p in related.projects" :key="'p'+p.id" class="rel-row">
              <el-link type="primary" @click="$router.push({ name: 'prjProjectDetail', params: { id: String(p.id) } })">{{ p.projectNo }}</el-link>
              <span>{{ p.projectName }}</span>
              <span class="muted">{{ dictLabel(projectStatusDict, p.status) }} · {{ p.progressPct == null ? '—' : p.progressPct + '%' }}</span>
            </div>
          </div>
          <div class="rel-group"><b class="rel-title">开票（{{ related.invoices.length }}）</b>
            <div v-if="!related.invoices.length" class="muted">未创建</div>
            <div v-for="i in related.invoices" :key="'i'+i.id" class="rel-row">
              <span>{{ i.invoiceNo }}</span><span>{{ dictLabel(invoiceTypeDict, i.invoiceType) }}</span>
              <span class="muted">{{ fmtMoney(i.amount) }} · {{ dictLabel(invoiceDict, i.status) }}</span>
            </div>
          </div>
          <div class="rel-group"><b class="rel-title">收款计划（{{ related.paymentPlans.length }}）</b>
            <div v-if="!related.paymentPlans.length" class="muted">未创建</div>
            <div v-for="pl in related.paymentPlans" :key="'pl'+pl.id" class="rel-row">
              <span>{{ pl.phaseName }}</span><span>{{ pl.percentage }}%</span>
              <span class="muted">{{ fmtMoney(pl.amount) }} · 计划 {{ fmtDateTime(pl.planDate) }} · {{ dictLabel(planDict, pl.status) }}</span>
            </div>
          </div>
        </el-card>
        <!-- SPRINT-UID-R15：财务与交底动作（开票/回款/交底/解冻——修复合同财务闭环无入口断链） -->
        <el-card shadow="never" style="margin-bottom: 16px">
          <div slot="header"><b>财务与交底</b></div>
          <div class="fin-actions">
            <el-button v-permission="'contract:invoice:apply'" size="small" type="primary" plain @click="invDialog = true">登记开票</el-button>
            <el-button v-permission="'contract:payment:create'" size="small" type="primary" plain @click="rcDialog = true">登记回款</el-button>
            <el-button v-permission="'contract:dispatch'" size="small" type="warning" plain @click="dpDialog = true">发起交底</el-button>
            <el-button v-if="c.invoiceFrozen" v-permission="'contract:unfreeze'" size="small" type="success" plain @click="unfreeze">解除冻结</el-button>
          </div>
          <div class="rel-group" style="margin-top:10px">
            <b class="rel-title">开票确认</b>
            <!-- B1：开票状态权威值为 APPLIED/CONFIRMED/REJECTED（CtInvoice），原 PENDING 判断永不命中 -->
            <div v-if="!related.invoices.some(i => i.status === 'APPLIED')" class="muted">无待确认开票</div>
            <div v-for="i in related.invoices.filter(x => x.status === 'APPLIED')" :key="'cfm'+i.id" class="rel-row">
              <span>{{ i.invoiceNo }}</span><span class="muted">{{ fmtMoney(i.amount) }}</span>
              <el-button v-permission="'contract:invoice:confirm'" size="mini" type="text" class="fin-act" @click="confirmInvoice(i)">确认开票</el-button>
            </div>
          </div>
          <!-- SPRINT-UID-R18：交底台账 + 确认已读（此前发送后无回执闭环） -->
          <div class="rel-group" style="margin-top:10px">
            <b class="rel-title">交底台账（{{ dispatches.length }}）</b>
            <div v-if="!dispatches.length" class="muted">未发起交底</div>
            <div v-for="d in dispatches" :key="'dp'+d.id" class="rel-row">
              <span>接收人 #{{ d.receiverId }}</span>
              <span class="muted" :title="d.dispatchContent">{{ (d.dispatchContent || '').slice(0, 14) }}</span>
              <span class="muted">{{ fmtDateTime(d.sentAt) }}</span>
              <span v-if="d.readAt" class="read-ok">已读</span>
              <el-button v-else size="mini" type="text" class="fin-act" @click="confirmRead(d)">确认已读</el-button>
            </div>
          </div>
        </el-card>
        <!-- SPRINT-UID-R16：接入 file-service 文件上传中心 -->
        <el-card shadow="never">
          <!-- BR-07 只读水印件 -->
          <div slot="header"><b>附件</b></div>
          <div style="margin-bottom: 8px">
            <el-upload
              :action="'/api/v1/files/upload'"
              name="file"
              :headers="fileUploadHeaders"
              :data="{ bizType: 'CONTRACT', bizId: String(id) }"
              :show-file-list="false"
              :on-success="onFileUpload"
              :on-error="onFileError">
              <el-button v-permission="'file:upload'" size="small" type="primary" plain icon="el-icon-upload2">上传附件</el-button>
            </el-upload>
          </div>
          <el-table v-if="attachments.length" :data="attachments" size="mini" max-height="180">
            <el-table-column prop="fileName" label="文件名" min-width="160">
              <template slot-scope="{ row }">
                <el-link type="primary" @click="downloadFile(row)">{{ row.fileName }}</el-link>
              </template>
            </el-table-column>
            <el-table-column prop="fileSize" label="大小" width="80" align="right">
              <template slot-scope="{ row }">{{ formatSize(row.fileSize) }}</template>
            </el-table-column>
            <el-table-column prop="uploaderId" label="上传者" width="80" />
            <el-table-column prop="createdAt" label="上传时间" width="140" />
          </el-table>
          <pt-empty v-else type="no-data" title="暂无附件" hint="上传后自动关联到本合同" />
        </el-card>
      </el-col>
    </el-row>

    <!-- SPRINT-UID-R15：登记开票弹窗 -->
    <el-dialog :close-on-click-modal="false" title="登记开票（FR-CT-14）" :visible.sync="invDialog" width="460px">
      <el-form label-width="100px" size="small">
        <el-form-item label="发票类型" required>
          <el-select v-model="invForm.invoiceType" style="width: 100%">
            <el-option value="VAT_SPECIAL" label="增值税专用发票" /><el-option value="VAT_NORMAL" label="增值税普通发票" />
          </el-select>
        </el-form-item>
        <el-form-item label="金额(元)" required><el-input-number v-model="invForm.amount" :min="0" style="width: 100%" /></el-form-item>
        <el-form-item label="税额(元)"><el-input-number v-model="invForm.taxAmount" :min="0" style="width: 100%" /></el-form-item>
        <el-form-item label="开票日期" required><el-date-picker v-model="invForm.invoiceDate" type="date" value-format="yyyy-MM-dd" style="width: 100%" /></el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="invDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="createInvoice">提交</el-button>
      </div>
    </el-dialog>

    <!-- SPRINT-UID-R15：登记回款弹窗 -->
    <el-dialog :close-on-click-modal="false" title="登记回款（FR-CT-15）" :visible.sync="rcDialog" width="460px">
      <el-form label-width="100px" size="small">
        <el-form-item label="回款金额(元)" required><el-input-number v-model="rcForm.amount" :min="0" style="width: 100%" /></el-form-item>
        <el-form-item label="回款日期" required><el-date-picker v-model="rcForm.receiptDate" type="date" value-format="yyyy-MM-dd" style="width: 100%" /></el-form-item>
        <el-form-item label="方式">
          <el-select v-model="rcForm.method" style="width: 100%">
            <el-option value="BANK" label="银行转账" /><el-option value="BILL" label="票据" /><el-option value="OTHER" label="其他" />
          </el-select>
        </el-form-item>
        <el-form-item label="银行流水号"><el-input v-model.trim="rcForm.bankRef" /></el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="rcDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="createReceipt(true)">登记并确认</el-button>
        <el-button size="small" @click="createReceipt(false)">仅登记</el-button>
      </div>
    </el-dialog>

    <!-- SPRINT-UID-R15：发起交底弹窗 -->
    <el-dialog :close-on-click-modal="false" title="发起交底（FR-CT-10，交底及时率 KPI 数据源）" :visible.sync="dpDialog" width="460px">
      <el-form label-width="110px" size="small">
        <el-form-item label="接收人ID列表" required>
          <el-input v-model.trim="dpForm.receiverIds" placeholder="逗号分隔，如：5,8,12" />
        </el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="dpDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="createDispatch">发送交底</el-button>
      </div>
    </el-dialog>

    <!-- SPRINT-UID-R16：变更台账 + 审批按钮（行内化，不再去审批中心找） -->
    <el-card shadow="never" style="margin-top: 16px">
      <div slot="header" style="display: flex; justify-content: space-between; align-items: center">
        <b>变更台账（{{ changes.length }}）</b>
        <el-button v-permission="'contract:change'" size="mini" type="primary" plain
                   @click="$router.push({ name: 'ctContract' })">去台账发起变更</el-button>
      </div>
      <el-empty v-if="!changes.length" description="本合同暂无变更单" :image-size="50" />
      <el-table v-else :data="changes" size="small">
        <el-table-column prop="changeNo" label="变更单号" width="140" />
        <el-table-column prop="changeType" label="类型" width="100">
          <template slot-scope="{ row }">{{ dictLabel(changeTypeDict, row.changeType) }}</template>
        </el-table-column>
        <el-table-column prop="amountDelta" label="金额增减" width="110" align="right">
          <template slot-scope="{ row }">
            <span :style="{ color: row.amountDelta > 0 ? 'var(--danger)' : (row.amountDelta < 0 ? 'var(--pri-500)' : 'inherit') }">
              {{ row.amountDelta == null ? '—' : (row.amountDelta > 0 ? '+' : '') + row.amountDelta }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="effectiveDate" label="生效日" width="110" />
        <el-table-column prop="approvalStatus" label="状态" width="110">
          <template slot-scope="{ row }">
            <pt-status-tag :value="row.approvalStatus || 'PENDING'" :dict="approvalDict" />
          </template>
        </el-table-column>
        <el-table-column label="审批" width="200">
          <template slot-scope="{ row }">
            <template v-if="row.approvalStatus === 'PENDING'">
              <el-button v-permission="'contract:change:approve'" size="mini" type="success" @click="approveChange(row, true)">通过</el-button>
              <el-button v-permission="'contract:change:approve'" size="mini" type="danger" plain @click="approveChange(row, false)">驳回</el-button>
            </template>
            <span v-else class="muted">已{{ row.approvalStatus === 'APPROVED' ? '通过' : '处理' }}</span>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <!-- 6 流转时间轴（操作留痕承载；逆序） -->
    <el-card shadow="never" style="margin-top: 16px">
      <div slot="header"><b>流转时间轴</b></div>
      <el-empty v-if="!logs.length" description="暂无流转记录" :image-size="50" />
      <el-timeline>
        <el-timeline-item v-for="l in logs" :key="l.id" :timestamp="l.createdAt">
          {{ l.action }} · {{ l.operateBy || '' }}
        </el-timeline-item>
      </el-timeline>
    </el-card>

    <!-- 7 审批记录（SPRINT-PRJ2：R8 审批流真实实例 + 节点时间线） -->
    <el-card shadow="never" style="margin-top: 16px">
      <div slot="header"><b>审批记录（CONTRACT_REVIEW{{ approval.approvalNo ? ' · ' + approval.approvalNo : '' }}）</b></div>
      <el-empty v-if="!approval.approvalNo" description="未走审批流（projlife.approval.enabled=false 直达，或未提交评审）" :image-size="50" />
      <el-timeline v-else>
        <el-timeline-item v-for="n in approvalNodes" :key="n.nodeSeq"
                          :type="n.status === 'APPROVED' ? 'success' : (n.status === 'REJECTED' ? 'danger' : (n.status === 'PENDING' ? 'primary' : 'info'))"
                          :timestamp="n.actedAt || ''">
          <b>#{{ n.nodeSeq }} {{ n.nodeName }}</b> ·
          <pt-status-tag :value="n.status" :dict="approvalDict" />
          <span v-if="n.comment" class="muted">意见：{{ n.comment }}</span>
        </el-timeline-item>
      </el-timeline>
    </el-card>

    <!-- 8 AI 风险（M7 四要素：等级 Tag/结论/依据/采纳忽略；生成入口在台账页） -->
    <el-dialog :close-on-click-modal="false" title="AI 风险分析（AI-001，不阻塞归档）" :visible.sync="riskDialog" width="min(960px, 92vw)">
      <pt-empty v-if="risks.length === 0 && !riskLoading" type="no-result" title="暂无 AI 风险记录" hint="在台账页对该合同执行 AI 风险分析后，这里显示结果" />
      <el-table v-else v-loading="riskLoading" :data="risks" size="mini">
        <el-table-column prop="riskLevel" label="等级" width="70">
          <template slot-scope="{ row }">
            <el-tag size="mini" :type="row.riskLevel === 'H' ? 'danger' : row.riskLevel === 'M' ? 'warning' : 'success'">
              {{ row.riskLevel === 'H' ? '红' : row.riskLevel === 'M' ? '黄' : '绿' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="riskType" label="条款" width="110" />
        <el-table-column prop="riskDesc" label="风险描述" min-width="200" show-overflow-tooltip />
        <el-table-column prop="suggestion" label="建议" min-width="160" />
        <el-table-column label="操作" width="110">
          <template slot-scope="{ row }">
            <el-button size="mini" type="text" @click="adoptRisk(row, true)">采纳</el-button>
            <el-button size="mini" type="text" @click="adoptRisk(row, false)">忽略</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-dialog>
  </div>
</template>

<script>
import { PtStatusTag, PtFormSection, PtBlockAlert, PtEmpty } from '@/components/pt'
import http, { showError } from '@/api/request'
import { fmtMoney, fmtDateTime } from '@/utils/format'
// B1：状态字典单一来源（E-13 补 REVIEWING；E-11/E-12 及开票/收款计划/变更类型；项目状态 E-14 用于关联单据）
import {
  CONTRACT_STATUS, CONTRACT_NATURE, BUSINESS_TYPE,
  INVOICE_STATUS, INVOICE_TYPE, PAYMENT_PLAN_STATUS, CHANGE_TYPE
} from '@/dicts/contract'
import { APPROVAL_STATUS, dictLabel } from '@/dicts/common'
import { PROJECT_STATUS } from '@/dicts/eng'

export default {
  name: 'ContractDetail',
  components: { PtStatusTag, PtFormSection, PtBlockAlert, PtEmpty },
  data() {
    return {
      c: {},
      aiSumLoading: false,
      riskDialog: false, risks: [], riskLoading: false,
      aiSummary: null,
      priceMasked: !this.$store.state.permissions.includes('contract:view_price'),
      related: { projects: [], invoices: [], paymentPlans: [] },
      approval: {},
      approvalNodes: [],
      logs: [],
      // B1：字典单一来源（原内联串缺 REVIEWING，已按 E-13 + 后端权威值补齐）
      statusDict: CONTRACT_STATUS,
      approvalDict: APPROVAL_STATUS,
      natureDict: CONTRACT_NATURE,
      bizDict: BUSINESS_TYPE,
      invoiceDict: INVOICE_STATUS,
      invoiceTypeDict: INVOICE_TYPE,
      planDict: PAYMENT_PLAN_STATUS,
      changeTypeDict: CHANGE_TYPE,
      projectStatusDict: PROJECT_STATUS,
      // B1：counterpartyId → md_customer.customerName 懒加载缓存
      customers: [],
      // SPRINT-UID-R15：财务与交底动作
      invDialog: false, invForm: { invoiceType: 'VAT_SPECIAL' },
      rcDialog: false, rcForm: { method: 'BANK' },
      dpDialog: false, dpForm: {},
      // SPRINT-UID-R16：变更台账 + 附件
      changes: [],
      attachments: [],
      // SPRINT-UID-R18：交底台账
      dispatches: []
    }
  },
  computed: {
    id() { return this.$route.params.id },
    editable() { return this.c.status === 'DRAFT' },
    readonlyTip() {
      // B1：合同状态无 FROZEN 枚举（权威值已核实），冻结语义走 invoiceFrozen 布尔
      if (this.c.invoiceFrozen) return '开票已冻结，主操作「去补建档」'
      if (['REVIEWING', 'REVIEWED'].indexOf(this.c.status) !== -1) return '审批/评审中，不可修改'
      if (['SIGNED', 'FILED', 'PERFORMING', 'CLOSED', 'CHANGED'].indexOf(this.c.status) !== -1) return '已生效单据，修改请走变更单'
      return ''
    },
    fileUploadHeaders() {
      const token = localStorage.getItem('pl_token')
      return token ? { Authorization: 'Bearer ' + token } : {}
    }
  },
  mounted() { this.load(); this.loadCustomers() },
  methods: {
    fmtMoney,
    fmtDateTime,
    dictLabel,
    /** B1：相对方 ID→名称（counterpartyId 权威指向 md_customer；/mdm/customers 端点已核实，无权限静默降级） */
    loadCustomers() {
      http.get('/mdm/customers', { params: { pageNum: 1, pageSize: 200 } }).then(body => {
        this.customers = (body.data && body.data.records) || []
      }).catch(() => {})
    },
    counterpartyName(v) {
      if (v === null || v === undefined || v === '') return '—'
      const hit = this.customers.find(c => c.id === v)
      return hit && hit.customerName ? hit.customerName : 'ID:' + v
    },
    /** B1：我方主体 ID→名称（后端暂无 /mdm/legal-entities 列表端点，降级格式化）
     *  TODO(mdm): 列表端点就绪后接入名称映射，替换 ID:{id} 兜底 */
    legalEntityName(v) {
      if (v === null || v === undefined || v === '') return '—'
      return 'ID:' + v
    },
    load() {
      http.get(`/contract/${this.id}`).then(body => { this.c = body.data }).catch(showError)
      // SPRINT-PRJ2：R8 审批流真实实例（CONTRACT_REVIEW by target）+ 节点
      http.get(`/approval/target/CONTRACT_REVIEW/${this.id}`).then(body => {
        this.approval = body.data || {}
        if (this.approval.id) {
          http.get(`/approval/${this.approval.id}/nodes`).then(nb => {
            this.approvalNodes = nb.data || []
          }).catch(() => {})
        } else {
          this.approvalNodes = []
        }
      }).catch(() => {})
      // SPRINT-PRJ1（F9）：关联单据链（项目/开票/收款计划）
      http.get(`/contract/${this.id}/related`).then(body => {
        this.related = body.data || { projects: [], invoices: [], paymentPlans: [] }
      }).catch(() => {})
      http.get('/system/logs', { params: { pageNum: 1, pageSize: 10, targetType: 'ct_contract', targetId: this.id } })
        .then(body => { this.logs = (body.data && body.data.records) || [] }).catch(() => {})
      // SPRINT-UID-R16：变更台账 + 附件
      http.get(`/contract/${this.id}/changes`).then(body => { this.changes = body.data || [] }).catch(() => {})
      http.get('/files', { params: { bizType: 'CONTRACT', bizId: String(this.id) } })
        .then(body => { this.attachments = body.data || [] }).catch(() => {})
      // SPRINT-UID-R18：交底台账
      http.get(`/contract/${this.id}/dispatches`).then(body => { this.dispatches = body.data || [] }).catch(() => {})
    },
    submitReview() { http.post(`/contract/${this.id}/review/submit`).then(() => { this.$message.success('已提交评审'); this.load() }).catch(showError) },
    seal() { http.post(`/contract/${this.id}/seal`, { copyCount: 1 }).then(() => { this.$message.success('已用印'); this.load() }).catch(showError) },
    goFiling() { this.$router.push(`/ct/contract/${this.id}/filing`) },
    /** M7：详情页 AI 风险由空壳提示升级为只读卡片（四要素：等级/结论/依据/采纳忽略）；
     *  生成入口仍在台账页（POST ai/risk 含降级链），此处读同一列表端点。 */
    aiRisk() {
      this.riskDialog = true
      this.riskLoading = true
      http.get('/contract/' + this.id + '/ai/risks').then(body => {
        this.risks = body.data || []
      }).catch(showError).finally(() => { this.riskLoading = false })
    },
    adoptRisk(row, adopted) {
      http.post(`/contract/ai/risks/${row.id}/adopt`, { adopted }).then(() => {
        this.$message.success(adopted ? '已采纳' : '已忽略')
        this.aiRisk()
      }).catch(showError)
    },
    genAiSummary() {
      // R31：AI 智能摘要（AI-018；载荷为脱敏后 summary——脱敏贯通 AI 链；降级走规则摘要）
      this.aiSumLoading = true
      this.aiSummary = null
      http.get('/contract/' + this.$route.params.id + '/ai-summary').then(body => {
        this.aiSummary = body.data
      }).catch(showError).finally(() => { this.aiSumLoading = false })
    },

    /* ---------- SPRINT-UID-R15：财务与交底闭环（原 4 组端点无 Web 入口） ---------- */
    createInvoice() {
      if (!this.invForm.amount || !this.invForm.invoiceDate) {
        this.$message.warning('金额与开票日期必填')
        return
      }
      http.post('/contract/invoices', { ...this.invForm, contractId: Number(this.id) }).then(() => {
        this.$message.success('开票已登记（待确认）')
        this.invDialog = false
        this.invForm = { invoiceType: 'VAT_SPECIAL' }
        this.load()
      }).catch(showError)
    },
    confirmInvoice(invoice) {
      http.post(`/contract/invoices/${invoice.id}/confirm`).then(() => {
        this.$message.success('开票已确认')
        this.load()
      }).catch(showError)
    },
    createReceipt(andConfirm) {
      if (!this.rcForm.amount || !this.rcForm.receiptDate) {
        this.$message.warning('回款金额与日期必填')
        return
      }
      const finish = msg => {
        this.$message.success(msg)
        this.rcDialog = false
        this.rcForm = { method: 'BANK' }
        this.load()
      }
      http.post('/contract/receipts', { ...this.rcForm, contractId: Number(this.id) }).then(body => {
        const rid = body.data
        if (andConfirm) {
          return http.post(`/contract/receipts/${rid}/confirm`)
            .then(() => finish('回款已登记并确认（回款进度指标取数）'))
        }
        finish('回款已登记（待确认）')
        return null
      }).catch(showError)
    },
    unfreeze() {
      this.$prompt('解除冻结原因（必填）', '解除开票冻结', {
        inputValidator: v => !!(v && v.trim()) || '原因必填',
        confirmButtonText: '解除', cancelButtonText: '取消'
      }).then(({ value }) => {
        http.post(`/contract/${this.id}/unfreeze`, { reason: value.trim() }).then(() => {
          this.$message.success('已解除冻结')
          this.load()
        }).catch(showError)
      }).catch(() => {})
    },
    createDispatch() {
      const receiverIds = (this.dpForm.receiverIds || '').split(',').map(s => Number(s.trim())).filter(n => n > 0)
      if (receiverIds.length === 0) {
        this.$message.warning('请输入接收人ID列表')
        return
      }
      http.post(`/contract/${this.id}/dispatch`, { receiverIds }).then(body => {
        this.$message.success('交底已发送 ' + (body.data || 0) + ' 人（及时率取数）')
        this.dpDialog = false
        this.dpForm = {}
        this.load()
      }).catch(showError)
    },
    /* ---------- SPRINT-UID-R18：交底回执 ---------- */
    confirmRead(d) {
      http.post(`/contract/dispatches/${d.id}/read`).then(() => {
        this.$message.success('已确认阅读（交底回执闭环）')
        this.load()
      }).catch(showError)
    },

    /* ---------- SPRINT-UID-R16：变更审批行内化 + 附件 ---------- */
    approveChange(row, approved) {
      this.$confirm(`确定${approved ? '通过' : '驳回'}变更单 ${row.changeNo || row.id}？`, '变更审批').then(() => {
        http.post(`/contract/changes/${row.id}/approve`, { approved }).then(() => {
          this.$message.success(approved ? '已通过' : '已驳回')
          this.load()
        }).catch(showError)
      }).catch(() => {})
    },
    onFileUpload(resp) {
      if (resp && resp.code === 0) {
        this.$message.success('附件上传成功')
        this.load()
      } else {
        this.$message.error('上传失败: ' + (resp && resp.message || '未知'))
      }
    },
    onFileError(err) { showError(err) },
    downloadFile(row) {
      // 走 axios 携带 Authorization（拦截器注入 token）；BR-07 水印合成件
      http.get(`/files/${row.id}/download`, { responseType: 'blob' }).then(blob => {
        const url = URL.createObjectURL(blob)
        const a = document.createElement('a')
        a.href = url
        a.download = row.fileName || ('file-' + row.id)
        document.body.appendChild(a); a.click(); document.body.removeChild(a)
        URL.revokeObjectURL(url)
      }).catch(showError)
    },
    formatSize(bytes) {
      if (!bytes) return '—'
      if (bytes < 1024) return bytes + 'B'
      if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(1) + 'K'
      return (bytes / 1024 / 1024).toFixed(2) + 'M'
    }
  }
}
</script>

<style scoped>
.pl-doc-head {
  height: 56px; display: flex; align-items: center; gap: 12px;
  background: var(--surface); border: 1px solid var(--line-2); border-radius: var(--r-3, 6px);
  padding: 0 20px; margin-bottom: 8px;
}
.pl-doc-no { font-family: var(--mono); font-size: 14px; color: var(--ink-2); }
.pl-doc-name { font-size: var(--fs-16, 16px); font-weight: 600; color: var(--ink); }
.pl-doc-meta { font-size: 12px; color: var(--ink-3); font-variant-numeric: tabular-nums; }
.pl-doc-actions {
  height: 48px; display: flex; align-items: center; gap: 8px; justify-content: flex-end;
  background: var(--surface); border: 1px solid var(--line-2); border-radius: var(--r-3, 6px);
  padding: 0 20px; margin-bottom: 8px;
}
.pl-readonly-tip { font-size: 12px; color: var(--ink-3); margin-right: auto; }
.pl-num { font-variant-numeric: tabular-nums; }
.muted { color: var(--ink-3); font-size: 12px; }
.rel-group { margin-bottom: 10px; }
.fin-actions { display: flex; flex-wrap: wrap; gap: 8px; }
.fin-act { color: var(--pri-500, #1F7B8C); font-weight: 600; }
.fin-act:hover { color: var(--pri-700, #155E6C); }
.rel-title { font-size: 13px; color: var(--ink-2); display: block; margin-bottom: 4px; }
.rel-row { display: flex; gap: 8px; align-items: center; font-size: 12px; padding: 2px 0; }
.read-ok { color: var(--ok); font-size: 12px; }
</style>
