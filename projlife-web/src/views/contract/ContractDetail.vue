<template>
  <!-- P5 单据详情七区（UID-03 §2.3，顺序固定禁止调换）：
       1 头部状态条 → 2 操作区 → 3 主体信息（左）→ 4 关联单据（右）→ 5 附件 → 6 流转时间轴 → 7 审批记录（暂以操作留痕承载）
       R43 控制台重设计：1、2 合并为页面头（标题行 + 操作行；页面自带页头 meta.headless）；3/4/5 两栏；6/7 并排。
       区域顺序、字段、按钮、权限点、禁用条件均不变。 -->
  <div class="pl-page cd">
    <div class="pl-page-head cd-head">
      <div class="pl-page-head-main">
        <nav class="pl-crumbs" aria-label="面包屑">
          <button class="cd-back" @click="$router.push('/ct/contract')">
            <pt-icon name="arrow-left" :size="14" />返回台账
          </button>
          <pt-icon name="chevron-right" :size="12" />
          <span aria-current="page">合同详情</span>
        </nav>
        <div class="cd-titleline">
          <h1 class="pl-page-title">{{ c.contractName || '合同详情' }}</h1>
          <pt-status-tag :value="c.status || 'DRAFT'" :dict="statusDict" />
        </div>
        <p class="pl-page-desc cd-meta">
          <span class="cd-no" aria-label="合同编号">{{ c.contractNo || '（未用印）' }}</span>
          <span>版本 V1.0</span>
          <span>更新 {{ fmtDateTime(c.updatedAt) }}</span>
        </p>
      </div>

      <!-- 2 操作区（主操作 1 + 次级 ≤4；状态导致只读按 §2.3(b)：主操作位换成只读原因） -->
      <div class="pl-page-head-actions cd-actions">
        <el-button v-if="editable" v-permission="'contract:review:submit'" type="primary" @click="submitReview">提交评审</el-button>
        <span v-else-if="readonlyTip" class="cd-readonly-tip"><pt-icon name="lock" :size="14" />{{ readonlyTip }}</span>
        <el-button v-permission="'contract:seal'" :disabled="c.status !== 'REVIEWED'" @click="seal">用印登记</el-button>
        <el-button v-permission="'contract:confirm'" :disabled="c.status !== 'SIGNED'" @click="goFiling">建档备案</el-button>
        <el-button class="pt-ai-btn" @click="aiRisk"><pt-icon name="wand-sparkles" :size="14" />AI 风险</el-button>
        <el-button class="pt-ai-btn" :loading="aiSumLoading" @click="genAiSummary"><pt-icon v-if="!aiSumLoading" name="wand-sparkles" :size="14" />AI 摘要</el-button>
      </div>
    </div>
    <!-- BR-02 冻结整页态（§2.3(b)：顶部条 + 去补建档） -->
    <pt-block-alert v-if="c.invoiceFrozen" block-code="BR-02"
                    reason="开票已冻结：第 4 个工作日未完成建档" link="/ct/contract" link-text="查看冻结清单" />

    <div class="cd-grid">
      <!-- 3 主体信息（左，语义分组） -->
      <div class="cd-main">
      <el-card shadow="never">
        <pt-form-section title="AI 要点摘要">
          <div v-if="aiSummary" class="pt-ai-panel">
            <div class="pt-ai-head">
              <pt-status-tag :value="aiSummary.engine === 'hermes' ? 'GREEN' : 'YELLOW'"
                             :dict="{ GREEN: 'Hermes 生成', YELLOW: '规则摘要（AI 降级）' }" />
              <span v-if="aiSummary.engine === 'hermes' && aiSummary.confidence !== null" class="pt-ai-meta">置信度 {{ aiSummary.confidence }}</span>
              <el-tag v-if="aiSummary.masked" size="mini" type="info">商务条款已脱敏</el-tag>
            </div>
            <p class="pt-ai-summary">{{ aiSummary.summary }}</p>
            <div v-if="aiSummary.highlights && aiSummary.highlights.length" class="pt-ai-group">
              <div class="pt-ai-group-title">要点</div>
              <ul><li v-for="(h, i) in aiSummary.highlights" :key="'dh' + i">{{ h }}</li></ul>
            </div>
          </div>
          <div v-else class="cd-ai-hint">
            <pt-icon name="sparkles" :size="16" />
            <span>点击右上角「AI 摘要」生成要点概述（Hermes 生成；AI 不可用自动走规则摘要）</span>
          </div>
        </pt-form-section>
        <pt-form-section title="基本信息">
          <el-descriptions :column="2" size="small">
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
        <div class="cd-two">
          <pt-form-section title="金额与付款">
            <el-descriptions :column="1" size="small">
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
            <el-descriptions :column="1" size="small">
              <el-descriptions-item label="签订日">{{ c.signDate || '—' }}</el-descriptions-item>
              <el-descriptions-item label="生效日">{{ c.effectiveDate || '—' }}</el-descriptions-item>
              <el-descriptions-item label="交付地址">{{ c.deliveryAddr || '—' }}</el-descriptions-item>
              <el-descriptions-item label="建档截止">{{ c.filingDeadline || '—' }}</el-descriptions-item>
            </el-descriptions>
          </pt-form-section>
        </div>
      </el-card>

      <!-- SPRINT-UID-R15：财务与交底动作（开票/回款/交底/解冻——修复合同财务闭环无入口断链） -->
      <el-card shadow="never">
        <div slot="header">财务与交底</div>
        <div class="cd-btns">
          <el-button v-permission="'contract:invoice:apply'" @click="invDialog = true">登记开票</el-button>
          <el-button v-permission="'contract:payment:create'" @click="rcDialog = true">登记回款</el-button>
          <el-button v-permission="'contract:dispatch'" @click="dpDialog = true">发起交底</el-button>
          <el-button v-if="c.invoiceFrozen" v-permission="'contract:unfreeze'" @click="unfreeze">解除冻结</el-button>
        </div>
        <div class="cd-fin-groups">
          <div class="cd-group">
            <div class="cd-group-title">开票确认</div>
            <!-- B1：开票状态权威值为 APPLIED/CONFIRMED/REJECTED（CtInvoice），原 PENDING 判断永不命中 -->
            <div v-if="!related.invoices.some(i => i.status === 'APPLIED')" class="pt-empty-line">无待确认开票</div>
            <div v-for="i in related.invoices.filter(x => x.status === 'APPLIED')" :key="'cfm'+i.id" class="cd-row">
              <span class="cd-row-main">{{ i.invoiceNo }}<span class="cd-row-meta">{{ fmtMoney(i.amount) }}</span></span>
              <el-button v-permission="'contract:invoice:confirm'" type="text" @click="confirmInvoice(i)">确认开票</el-button>
            </div>
          </div>
          <!-- SPRINT-UID-R18：交底台账 + 确认已读（此前发送后无回执闭环） -->
          <div class="cd-group">
            <div class="cd-group-title">交底台账<span class="cd-count">{{ dispatches.length }}</span></div>
            <div v-if="!dispatches.length" class="pt-empty-line">未发起交底</div>
            <div v-for="d in dispatches" :key="'dp'+d.id" class="cd-row cd-row--wrap">
              <span class="cd-row-main">接收人 #{{ d.receiverId }}<span class="cd-row-meta" :title="d.dispatchContent">{{ (d.dispatchContent || '').slice(0, 14) }}</span></span>
              <span class="cd-row-meta">{{ fmtDateTime(d.sentAt) }}</span>
              <span v-if="d.readAt" class="read-ok">已读</span>
              <el-button v-else type="text" @click="confirmRead(d)">确认已读</el-button>
            </div>
          </div>
        </div>
      </el-card>
      </div>

      <div class="cd-side">
        <!-- 4 关联单据 -->
        <el-card shadow="never">
          <div slot="header">关联单据</div>
          <div class="cd-group">
            <div class="cd-group-title">关联项目<span class="cd-count">{{ related.projects.length }}</span></div>
            <div v-if="!related.projects.length" class="pt-empty-line">未创建</div>
            <div v-for="p in related.projects" :key="'p'+p.id" class="cd-row">
              <el-link type="primary" @click="$router.push({ name: 'prjProjectDetail', params: { id: String(p.id) } })">{{ p.projectNo }}</el-link>
              <span class="cd-row-main" :title="p.projectName">{{ p.projectName }}</span>
              <span class="cd-row-meta">{{ dictLabel(projectStatusDict, p.status) }} · {{ p.progressPct == null ? '—' : p.progressPct + '%' }}</span>
            </div>
          </div>
          <div class="cd-group">
            <div class="cd-group-title">开票<span class="cd-count">{{ related.invoices.length }}</span></div>
            <div v-if="!related.invoices.length" class="pt-empty-line">未创建</div>
            <div v-for="i in related.invoices" :key="'i'+i.id" class="cd-row">
              <span class="cd-row-main">{{ i.invoiceNo }}</span>
              <span class="cd-row-meta">{{ dictLabel(invoiceTypeDict, i.invoiceType) }} · {{ fmtMoney(i.amount) }} · {{ dictLabel(invoiceDict, i.status) }}</span>
            </div>
          </div>
          <div class="cd-group">
            <div class="cd-group-title">收款计划<span class="cd-count">{{ related.paymentPlans.length }}</span></div>
            <div v-if="!related.paymentPlans.length" class="pt-empty-line">未创建</div>
            <div v-for="pl in related.paymentPlans" :key="'pl'+pl.id" class="cd-row cd-row--wrap">
              <span class="cd-row-main"><b>{{ pl.phaseName }}</b> · {{ pl.percentage }}%</span>
              <span class="cd-row-meta">{{ fmtMoney(pl.amount) }} · 计划 {{ fmtDateTime(pl.planDate) }} · {{ dictLabel(planDict, pl.status) }}</span>
            </div>
          </div>
        </el-card>

        <!-- 5 附件（SPRINT-UID-R16：接入 file-service 文件上传中心；BR-07 只读水印件） -->
        <el-card shadow="never">
          <div slot="header" class="cd-card-head">
            <span>附件<span class="cd-count">{{ attachments.length }}</span></span>
            <el-upload :action="'/api/v1/files/upload'" name="file" :headers="fileUploadHeaders"
                       :data="{ bizType: 'CONTRACT', bizId: String(id) }" :show-file-list="false"
                       :on-success="onFileUpload" :on-error="onFileError">
              <el-button v-permission="'file:upload'" class="cd-card-action"><pt-icon name="upload" :size="14" />上传附件</el-button>
            </el-upload>
          </div>
          <el-table v-if="attachments.length" :data="attachments" size="small" max-height="200">
            <el-table-column prop="fileName" label="文件名" min-width="160" show-overflow-tooltip>
              <template slot-scope="{ row }">
                <el-link type="primary" @click="downloadFile(row)">{{ row.fileName }}</el-link>
              </template>
            </el-table-column>
            <el-table-column prop="fileSize" label="大小" width="76" align="right">
              <template slot-scope="{ row }">{{ formatSize(row.fileSize) }}</template>
            </el-table-column>
            <el-table-column prop="uploaderId" label="上传者" width="84" />
            <el-table-column prop="createdAt" label="上传时间" width="150" />
          </el-table>
          <div v-else class="pt-empty-line">暂无附件 · 上传后自动关联到本合同</div>
        </el-card>
      </div>
    </div>

    <!-- SPRINT-UID-R16：变更台账 + 审批按钮（行内化，不再去审批中心找） -->
    <el-card shadow="never" class="cd-card">
      <div slot="header" class="cd-card-head">
        <span>变更台账<span class="cd-count">{{ changes.length }}</span></span>
        <el-button v-permission="'contract:change'" class="cd-card-action" @click="$router.push({ name: 'ctContract' })">去台账发起变更</el-button>
      </div>
      <div v-if="!changes.length" class="pt-empty-line">本合同暂无变更单</div>
      <el-table v-else :data="changes" size="small" class="pt-bleed">
        <el-table-column prop="changeNo" label="变更单号" width="160" />
        <el-table-column prop="changeType" label="类型" width="110">
          <template slot-scope="{ row }">{{ dictLabel(changeTypeDict, row.changeType) }}</template>
        </el-table-column>
        <el-table-column prop="amountDelta" label="金额增减" width="120" align="right">
          <template slot-scope="{ row }">
            <span class="pl-num" :class="row.amountDelta > 0 ? 'is-up' : (row.amountDelta < 0 ? 'is-down' : '')">
              {{ row.amountDelta == null ? '—' : (row.amountDelta > 0 ? '+' : '') + row.amountDelta }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="effectiveDate" label="生效日" width="120" />
        <el-table-column prop="approvalStatus" label="状态" width="110">
          <template slot-scope="{ row }">
            <pt-status-tag :value="row.approvalStatus || 'PENDING'" :dict="approvalDict" />
          </template>
        </el-table-column>
        <el-table-column label="审批" width="170">
          <template slot-scope="{ row }">
            <template v-if="row.approvalStatus === 'PENDING'">
              <el-button v-permission="'contract:change:approve'" type="text" @click="approveChange(row, true)">通过</el-button>
              <el-button v-permission="'contract:change:approve'" type="text" class="is-danger" @click="approveChange(row, false)">驳回</el-button>
            </template>
            <span v-else class="cd-row-meta">已{{ row.approvalStatus === 'APPROVED' ? '通过' : '处理' }}</span>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <div class="cd-grid-2">
      <!-- 6 流转时间轴（操作留痕承载；逆序） -->
      <el-card shadow="never">
        <div slot="header">流转时间轴</div>
        <div v-if="!logs.length" class="pt-empty-line">暂无流转记录</div>
        <el-timeline v-else>
          <el-timeline-item v-for="l in logs" :key="l.id" :timestamp="l.createdAt">
            {{ l.action }} · {{ l.operateBy || '' }}
          </el-timeline-item>
        </el-timeline>
      </el-card>

      <!-- 7 审批记录（SPRINT-PRJ2：R8 审批流真实实例 + 节点时间线） -->
      <el-card shadow="never">
        <div slot="header" class="cd-card-head">
          <span>审批记录</span>
          <span v-if="approval.approvalNo" class="cd-card-meta">CONTRACT_REVIEW · {{ approval.approvalNo }}</span>
        </div>
        <div v-if="!approval.approvalNo" class="pt-empty-line">未走审批流（projlife.approval.enabled=false 直达，或未提交评审）</div>
        <el-timeline v-else>
          <el-timeline-item v-for="n in approvalNodes" :key="n.nodeSeq"
                            :type="n.status === 'APPROVED' ? 'success' : (n.status === 'REJECTED' ? 'danger' : (n.status === 'PENDING' ? 'primary' : 'info'))"
                            :timestamp="n.actedAt || ''">
            <span class="cd-node">#{{ n.nodeSeq }} {{ n.nodeName }}</span>
            <pt-status-tag :value="n.status" :dict="approvalDict" />
            <span v-if="n.comment" class="cd-row-meta">意见：{{ n.comment }}</span>
          </el-timeline-item>
        </el-timeline>
      </el-card>
    </div>

    <!-- 8 AI 风险（M7 四要素：等级 Tag/结论/依据/采纳忽略；生成入口在台账页） -->
    <el-dialog :close-on-click-modal="false" title="AI 风险分析（AI-001，不阻塞归档）" :visible.sync="riskDialog" width="min(960px, 92vw)">
      <pt-empty v-if="risks.length === 0 && !riskLoading" type="no-result" title="暂无 AI 风险记录" hint="在台账页对该合同执行 AI 风险分析后，这里显示结果" />
      <el-table v-else v-loading="riskLoading" :data="risks" size="small">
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
            <el-button type="text" @click="adoptRisk(row, true)">采纳</el-button>
            <el-button type="text" @click="adoptRisk(row, false)">忽略</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-dialog>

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
        <el-button @click="invDialog = false">取消</el-button>
        <el-button type="primary" @click="createInvoice">提交</el-button>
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
        <el-button @click="rcDialog = false">取消</el-button>
        <el-button @click="createReceipt(false)">仅登记</el-button>
        <el-button type="primary" @click="createReceipt(true)">登记并确认</el-button>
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
        <el-button @click="dpDialog = false">取消</el-button>
        <el-button type="primary" @click="createDispatch">发送交底</el-button>
      </div>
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
/* 合同详情（R43 控制台重设计）：页面头 + 两栏主体 + 并排的留痕区 */
.cd-head { align-items: flex-end; }
.cd-back {
  display: inline-flex; align-items: center; gap: 2px; padding: 0; border: none; background: none;
  color: var(--ink-3); font: inherit; cursor: pointer;
  transition: color var(--dur-fast) var(--ease-out);
}
.cd-back:hover { color: var(--pri-text); }
.cd-back:focus-visible { outline: 2px solid var(--focus-ring); outline-offset: 2px; border-radius: var(--r-1); }
.cd-titleline { display: flex; align-items: center; gap: 10px; min-width: 0; }
.cd-titleline .pl-page-title { min-width: 0; overflow-wrap: anywhere; }
.cd-meta { display: flex; align-items: center; flex-wrap: wrap; gap: 12px; font-variant-numeric: tabular-nums; }
.cd-no { font-family: var(--mono); color: var(--ink-2); }
.cd-actions { flex-wrap: wrap; justify-content: flex-end; max-width: 640px; }
.cd-readonly-tip {
  display: inline-flex; align-items: center; gap: 6px; margin-right: 4px;
  font-size: var(--text-xs); line-height: 18px; color: var(--ink-3);
}
.cd-head + .pl-block-alert { margin: -8px 0 16px; }

/* 两栏：主体 2 / 侧栏 1；留痕两卡并排 */
.cd-grid { display: grid; grid-template-columns: minmax(0, 2fr) minmax(0, 1fr); gap: 16px; align-items: start; margin-bottom: 16px; }
.cd-main, .cd-side { display: grid; gap: 16px; }
/* 宽卡里的两个分组并排 */
.cd-fin-groups { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px; margin-top: 14px; }
.cd-fin-groups .cd-group + .cd-group { margin-top: 0; padding-top: 0; border-top: none; }
/* 留痕两卡并排、等高（默认 stretch） */
.cd-grid-2 { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px; }
.cd-two { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px 32px; }
.cd-card { margin-bottom: 16px; }
.cd-card-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.cd-card-meta { font-family: var(--mono); font-size: var(--text-xs); font-weight: var(--fw-regular); color: var(--ink-3); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.cd-card-action { font-weight: var(--fw-medium); }

/* 键值组（el-descriptions 非边框模式）：标签定宽、弱化；值 13 字 */
.cd-main ::v-deep .el-descriptions-item__label { min-width: 64px; font-size: var(--text-sm); font-weight: var(--fw-regular); color: var(--ink-3); }
.cd-main ::v-deep .el-descriptions-item__content { font-size: var(--text-sm); color: var(--ink); overflow-wrap: anywhere; }
.cd-main ::v-deep .el-descriptions :not(.is-bordered) .el-descriptions-item__cell { padding-bottom: 6px; }
.cd-ai-hint {
  display: flex; align-items: flex-start; gap: 8px; padding: 12px 14px;
  background: var(--surface-2); border: 1px dashed var(--line-2); border-radius: var(--r-2);
  font-size: var(--text-sm); line-height: 20px; color: var(--ink-3);
}
.cd-ai-hint .pt-icon { flex-shrink: 0; margin-top: 2px; color: var(--ink-4); }

/* 侧栏分组：小标题 + 计数 + 列表行 */
.cd-group + .cd-group { margin-top: 14px; padding-top: 14px; border-top: 1px solid var(--line); }
.cd-group-title {
  display: flex; align-items: center; gap: 6px; margin-bottom: 4px;
  font-size: var(--text-xs); font-weight: var(--fw-medium); color: var(--ink-3);
}
.cd-count {
  display: inline-block; min-width: 18px; padding: 0 5px; text-align: center; line-height: 18px;
  border-radius: var(--r-pill); background: var(--surface-3); color: var(--ink-2);
  font-weight: var(--fw-medium); font-variant-numeric: tabular-nums;
}
.cd-row {
  display: flex; align-items: center; gap: 8px; min-height: 34px; padding: 6px 0;
  border-bottom: 1px solid var(--line); font-size: var(--text-sm); color: var(--ink);
}
.cd-row:last-of-type { border-bottom: none; }
.cd-row--wrap { flex-wrap: wrap; }
.cd-row-main { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.cd-row-main b { font-weight: var(--fw-semibold); }
.cd-row-main .cd-row-meta { margin-left: 8px; }
.cd-row-meta { flex-shrink: 0; font-size: var(--text-xs); color: var(--ink-3); font-variant-numeric: tabular-nums; }
.cd-row .el-button { flex-shrink: 0; }
.cd-btns { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 14px; }
.cd-btns .el-button + .el-button { margin-left: 0; }
.read-ok { flex-shrink: 0; font-size: var(--text-xs); color: var(--ok-ink); }

/* 变更金额增减：正数红、负数主色（文字色取 -ink/-text 档，保证 ≥4.5） */
.pl-num.is-up { color: var(--danger-ink); }
.pl-num.is-down { color: var(--pri-text); }
.cd-node { margin-right: 8px; font-weight: var(--fw-semibold); color: var(--ink); }

@media (max-width: 1200px) {
  .cd-grid, .cd-grid-2 { grid-template-columns: minmax(0, 1fr); }
}
/* 手机宽：页头操作区换到标题下方并左对齐；并排的两个分组改上下堆叠 */
@media (max-width: 600px) {
  .cd-actions { justify-content: flex-start; }
  .cd-fin-groups, .cd-two { grid-template-columns: minmax(0, 1fr); }
  /* 描述表两列放不下：每对键值各占一行，格内按「标签 | 值」两栏排
     （Element 2.15 非边框模式：一行一个 tbody，标签与值是同一单元格里并列的行内元素） */
  .cd-main ::v-deep .el-descriptions__table,
  .cd-main ::v-deep .el-descriptions__table tbody { display: block; }
  .cd-main ::v-deep .el-descriptions-row,
  .cd-main ::v-deep .el-descriptions-item__cell { display: block; }
  .cd-main ::v-deep .el-descriptions-item__container { display: grid; grid-template-columns: max-content minmax(0, 1fr); column-gap: 8px; }
}
</style>
