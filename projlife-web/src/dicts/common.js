/**
 * 状态字典单一来源（B1 整改：UI 域 P1——消除枚举原文直显）。
 * 消费格式对齐 PtStatusTag 的 dict 语法：'KEY:中文,KEY:中文'（组件同时接受 {KEY:'中文'} 对象）。
 * 全站状态/枚举文案只在此目录维护，页面一律 import，禁止页面内联字典串。
 */

/** E-20 计量单位（受控 8 种，B1 遗留——MaterialsTab 下拉/显示曾直出英文） */
export const UNIT_E20 = 'PCS:件,M:米,M2:平方米,KG:千克,T:吨,L:升,SET:套,ROOT:根'

/** 盘点归因（CountTab 下拉，值与后端 InventoryCountService 一致） */
export const CHECK_CAUSE = 'DOC_LAG:单据滞后,REPLENISH_UNBOOKED:补录未记账,MIX_ENTITY:混法人库存,PICK_ERROR:拣选错误,LOST:丢失,MEASURE:计量误差'

/** 成本项类型（CostCenter 下拉，值与后端 cost_item 一致） */
export const COST_TYPE = 'MATERIAL:材料费,LABOR:人工费,EQUIPMENT:设备费,SUBCONTRACT:分包费,DESIGN:设计费,FINANCE:财务费用,OTHER:其他'

/** 操作日志模块（Logs 下拉——sys_operation_log.module 取值域） */
export const LOG_MODULE = 'org:组织权限,system:系统管理,contract:合同,mdm:主数据,file:文件,opportunity:商机'

/** E-02 通用状态（sys_department/sys_dict_type/sys_dict_item 等 status 字段权威值域——
 *  V3 种子 type_id=2 common_status 与各 Service 默认值 "ACTIVE" 核实） */
export const COMMON_STATUS = 'ACTIVE:启用,FROZEN:停用,PENDING:待激活'

/** 部门类型（sys_department.dept_type：V2 种子 + DeptService 取值 COMPANY/DEPT/GROUP） */
export const DEPT_TYPE = 'COMPANY:公司,DEPT:部门,GROUP:组'

/** Hermes 推理档位（AgentConfig 下拉，值与 sys_config ai.agent.hermes.reasoning 一致） */
export const REASONING = 'none:不限制,minimal:最小,low:低,medium:中,high:高'

/** BOM 13 条校验级别（Boms 校验结果 tag） */
export const VERIFY_LEVEL = 'ERROR:错误,WARN:警告,INFO:提示'

/** 主数据聚类候选状态（MdmAiClusterService 人工确认流） */
export const CLUSTER_STATUS = 'NEW:待确认,CONFIRMED:已确认,REJECTED:已驳回'

/** 看板灯色（Kanban 灯色列——值即后端 kb_card 灯色口径） */
export const KB_LIGHT = 'GREEN:绿灯,YELLOW:黄灯,RED:红灯'

/** 看板卡片状态（KbMy 卡片 tag，KbCardService 状态机；R45 补 DOING——后端状态机含 DOING） */
export const KB_CARD_STATUS = 'TODO:待办,DOING:进行中,BLOCKED:阻塞,ESCALATED:已升级,DONE:已闭环'

/** R45 红灯预警分级（docs/KB-REDLIGHT-ROLES.md §三）：severity 由后端按升级/红灯/指标黄灯判定 */
export const KB_RED_SEVERITY = 'CRITICAL:危急,HIGH:高,MEDIUM:关注'

/** R45 跨部门协同申请（kb_cooperation 状态机与类型） */
export const KB_COOP_STATUS = 'PENDING:待响应,ACCEPTED:已受理,REJECTED:已婉拒'
export const KB_COOP_TYPE = 'SUPPORT:协助,RESOURCE:资源协调,DECISION:决策上报'

/** 主数据项目档案状态（MdProjectService 状态机） */
export const MDM_PROJECT_STATUS = 'SIGNED_PENDING:签约待启动,IN_PROGRESS:进行中,CLOSED:已关闭'

/** APS 排产状态（ApsService 状态机） */
export const APS_STATUS = 'CALCULATING:计算中,PLANNED:已排产,ADJUSTED:已调整,PUBLISHED:已发布'

/** QMS 检验结论（E-28 PASS/CONCESSION/REJECT/SCREEN + 前端待检验兜底） */
export const QMS_RESULT = 'PENDING:待检验,PASS:合格,CONCESSION:让步接收,REJECT:拒收,SCREEN:全检筛选'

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
