/**
 * 状态字典单一来源（B1 整改：UI 域 P1——消除枚举原文直显）。
 * 消费格式对齐 PtStatusTag 的 dict 语法：'KEY:中文,KEY:中文'（组件同时接受 {KEY:'中文'} 对象）。
 * 全站状态/枚举文案只在此目录维护，页面一律 import，禁止页面内联字典串。
 */

/** 通用审批节点状态（R05/R08 审批流节点、合同变更单审批） */
export const APPROVAL_STATUS = 'PENDING:待审批,APPROVED:已通过,REJECTED:已驳回,SKIPPED:已跳过'

/** 用户账号状态（org user：ACTIVE/FROZEN） */
export const USER_STATUS = 'ACTIVE:在职,FROZEN:已冻结'

/** 商机意向等级 H/M/L（crm_opportunity.intention_level，默认 M） */
export const INTENTION_LEVEL = 'H:高,M:中,L:低'

/** 紧急度（inv_replenish.urgency 等） */
export const URGENCY = 'NORMAL:普通,HIGH:高,URGENT:紧急'

/** 三方对象类型（thd 黑名单/考核 targetType） */
export const THD_TARGET_TYPE = 'SUPPLIER:供应商,CREW:班组,WORKER:人员'

/** 考核定级（四维评价：均分 A≥90 / B≥75 / C≥60 / D） */
export const EVAL_GRADE = 'A:优,B:良,C:中,D:差'

/** 标讯公告状态（bid_notice.status） */
export const BID_NOTICE_STATUS = 'ACTIVE:有效,SUPERSEDED:已被变更,CONVERTED:已转商机,CLOSED:已关闭,EXCLUDED:已排除'

/** 标讯数据源状态（bid_source.status） */
export const BID_SOURCE_STATUS = 'PENDING_REVIEW:待审核,ACTIVE:抓取中,DISABLED:已停用'

/** 标讯匹配级别（bid_match.level） */
export const BID_MATCH_LEVEL = 'HIGH:高匹配,MEDIUM:中匹配,ARCHIVED:归档'

/** 集成运维：开关量（sys Monitor 启用/禁用） */
export const OPS_SWITCH = 'ON:已启用,OFF:已禁用'
/** 集成运维：健康探测（适配器可用/门户探测 UP-DOWN） */
export const OPS_HEALTH = 'UP:可用,DOWN:不可用,UNKNOWN:—'
/** 集成运维：配置齐备（凭据/Webhook 密钥/JWT） */
export const OPS_CONFIG = 'SET:已配置,UNSET:未配置'

/** 'KEY:中文,...' 或 {KEY:'中文'} → [{ value, label }]，供 el-select 等下拉复用 */
export function dictOptions(dict) {
  return parseDict(dict)
}

/** dict 查中文标签（与 PtStatusTag 同口径：未知值回退原值；空值返回空串便于页面补 '—'） */
export function dictLabel(dict, value) {
  if (value === null || value === undefined || value === '') return ''
  const hit = parseDict(dict).find(o => o.value === String(value))
  return hit ? hit.label : String(value)
}

function parseDict(dict) {
  if (!dict) return []
  if (typeof dict === 'object') {
    return Object.keys(dict).map(k => ({ value: k, label: dict[k] }))
  }
  return dict.split(',').map(pair => {
    const i = pair.indexOf(':')
    return i > 0 ? { value: pair.slice(0, i).trim(), label: pair.slice(i + 1).trim() } : null
  }).filter(Boolean)
}
