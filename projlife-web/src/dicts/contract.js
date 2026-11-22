/**
 * 合同域状态字典单一来源（B1 整改）。
 * 权威值已对照后端核实：CtContract/CtInvoice/CtContractPaymentPlan 实体注释 +
 * 《02-领域模型与数据字典》E-11/E-12/E-13。
 */

/** 合同状态（E-13 contract_status；REVIEWING 为 review/submit 置入的评审中流转态，后端已核实） */
export const CONTRACT_STATUS = 'DRAFT:编辑中,REVIEWING:评审中,REVIEWED:已评审,SIGNED:已签署,PERFORMING:履行中,ACCEPTED:已验收,WARRANTY:质保期中,CLOSED:已关闭,CHANGED:已变更,PAUSED:已暂停'

/** 合同性质（E-11 contract_nature） */
export const CONTRACT_NATURE = 'XS:销售合同,CG:采购外包合同,KJ:框架协议'

/** 业务类型（E-12 business_type） */
export const BUSINESS_TYPE = 'AZFW:安装服务,AZFWXF:消防安装服务,DJFW:定检服务,DTAZFW:升降机安装服务,SB:设备供货,BJ:备件,JS:技术服务'

/** 合同性质 → 允许的业务类型联动（E-11 × E-12，起草表单过滤用） */
export const BUSINESS_BY_NATURE = {
  XS: ['SB', 'AZFW', 'AZFWXF', 'DTAZFW', 'BJ', 'DJFW', 'JS'],
  CG: ['AZFW', 'AZFWXF', 'DTAZFW'],
  KJ: ['DJFW', 'JS']
}

/** 开票状态（CtInvoice：APPLIED/CONFIRMED/REJECTED） */
export const INVOICE_STATUS = 'APPLIED:待确认,CONFIRMED:已确认,REJECTED:已驳回'

/** 发票类型（ct_invoice.invoice_type） */
export const INVOICE_TYPE = 'VAT_SPECIAL:增值税专用发票,VAT_NORMAL:增值税普通发票'

/** 收款计划状态（CtContractPaymentPlan：PENDING/PARTIAL/RECEIVED） */
export const PAYMENT_PLAN_STATUS = 'PENDING:待收款,PARTIAL:部分收款,RECEIVED:已收款'

/** 变更类型（ct_contract_change.change_type） */
export const CHANGE_TYPE = 'AMOUNT:金额变更,SCOPE:范围变更,TERM:期限变更,OTHER:其他'
