/**
 * 采购/供应链域状态字典单一来源（B1 整改）。
 * 权威值已对照后端核实：ScmService/ReplenishService 状态机 +
 * 《02-领域模型与数据字典》E-34/E-38/E-39。
 */

/** 采购需求状态（ScmService：OPEN/MERGED/CLOSED；旧 PENDING/ORDERED/CANCELLED 为错误枚举，B1 修正） */
export const REQ_STATUS = 'OPEN:待处理,MERGED:已合并,CLOSED:已关闭'

/** 采购订单状态（E-34 po_status） */
export const PO_STATUS = 'DRAFT:编辑中,DISPATCHED:已下发,PARTIAL:部分到货,RECEIVED:全部到货,CLOSED:已关闭,PARTIAL_RETURN:部分退货,ALL_RETURN:全部退货'

/** 补货状态（ReplenishService：PENDING/APPROVED/ISSUED/BACKFILLED/LOCKED） */
export const REPLENISH_STATUS = 'PENDING:待审批,APPROVED:已审批,ISSUED:已发料,BACKFILLED:已回填,LOCKED:已锁定'

/** 呆滞物料状态（inv_slow_moving：CANDIDATE/CONFIRMED/DISPOSING/DISPOSED） */
export const SLOW_STATUS = 'CANDIDATE:候选,CONFIRMED:已确认,DISPOSING:处置中,DISPOSED:已处置'

/** 呆滞责任归因（E-38 slow_responsibility） */
export const SLOW_RESPONSIBILITY = 'DESIGN:设计变更,PURCHASE_OVER:采购过量,PRODUCTION_LEFT:生产剩余,ORDER_CANCEL:客户取消,QUALITY:质量退回,HISTORY:历史遗留'

/** 呆滞处置方式（E-39 disposal_method） */
export const DISPOSAL_METHOD = 'REUSE:优先领用,SERVICE:工程售后利用,REMODEL:改制利用,SELL:折价出售,SCRAP:报废,CUSTOMER:客户消化'
