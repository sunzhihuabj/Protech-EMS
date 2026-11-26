/**
 * 工程/项目/生产域状态字典单一来源（B1 整改）。
 * 权威值已对照后端核实：ThdPortalService/ProjectService/MesService +
 * 《02-领域模型与数据字典》E-14/E-16/E-26。
 */

/** 三方人员项目授权状态（ThdWorkerProject：GRANTED/REVOKED/FROZEN；EXPIRED 由 job 到期扫描置入） */
/** 第三方人员状态（DispatchTab 工人下拉 label 后缀） */
export const WORKER_STATUS = 'ACTIVE:在职,PENDING:待激活,FROZEN:已冻结'

/** 第三方授权状态（ThdPortal） */
export const THD_GRANT_STATUS = 'GRANTED:生效中,REVOKED:已撤销,FROZEN:已冻结,EXPIRED:已到期'

/** 三方黑名单状态（ThdBlacklist：ACTIVE/RELEASED） */
export const THD_BLACKLIST_STATUS = 'ACTIVE:生效中,RELEASED:已解除'

/** 档案状态（ArcArchive/ArcBorrow：IN/OUT/OVERDUE/RETURNED/DESTROYED） */
export const ARC_STATUS = 'IN:在库,OUT:借出,OVERDUE:逾期,RETURNED:已归还,DESTROYED:已销毁'

/** 项目状态（E-14 prj_status） */
export const PROJECT_STATUS = 'NOT_STARTED:未启动,IN_PROGRESS:进行中,COMPLETED:已完成,CLOSED:已关闭,PAUSED:已暂停,CANCELLED:已取消'

/** 项目任务状态（E-16 task_status） */
export const TASK_STATUS = 'TODO:未开始,DOING:进行中,DONE:已完成,DELAYED:已延期,PAUSED:暂停,CANCELLED:取消,PENDING_APPROVAL:待审批'

/** 生产订单状态（MesProductionOrder：PENDING/RUNNING/COMPLETED/CLOSED） */
export const MES_ORDER_STATUS = 'PENDING:待下达,RUNNING:生产中,COMPLETED:已完工,CLOSED:已关闭'

/** 工序单状态（E-26 process_status：TODO/DOING/WAIT_QC/DONE/LOCKED） */
export const MES_PROCESS_STATUS = 'TODO:待开工,DOING:生产中,WAIT_QC:待检,DONE:已完成,LOCKED:已锁定'

/** 生产订单类型（mo_type） */
export const MES_MO_TYPE = 'STANDARD:标准,BATCH:批量,ENGINEERING:工程'

/** ECO 变更单状态（EcoService：create→SUBMITTED，approve→EFFECTED/REJECTED，已对照后端核实） */
export const ECO_STATUS = 'SUBMITTED:待生效,EFFECTED:已生效,REJECTED:已驳回'
