/**
 * CRM 域状态字典单一来源（第二批 UID-04 列表页推广补齐）。
 * 消费格式对齐 PtStatusTag 的 dict 语法：'KEY:中文,KEY:中文'。
 * 权威值已对照后端核实（projlife-dev module-crm）：
 * - OpportunityService：create/convert→TRACKING、convert→WON、lose→LOST、reopen→TRACKING
 * - QuotationService：create→DRAFT、submit→SUBMITTED、decide→WON/LOST
 */

/** 商机状态（crm_opportunity.status：TRACKING/WON/LOST） */
export const OPPORTUNITY_STATUS = 'TRACKING:跟踪中,WON:已成交,LOST:已关闭'

/** 报价单状态（crm_quotation.status：DRAFT/SUBMITTED/WON/LOST） */
export const QUOTATION_STATUS = 'DRAFT:草稿,SUBMITTED:已提交,WON:已定标,LOST:未中标'
