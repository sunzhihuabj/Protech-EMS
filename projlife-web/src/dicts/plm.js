/**
 * PLM 域状态字典单一来源（第二批 UID-04 列表页推广补齐）。
 * 消费格式对齐 PtStatusTag 的 dict 语法：'KEY:中文,KEY:中文'。
 * 权威值已对照后端核实（projlife-dev module-plm BomService 状态机字面量）：
 * create→DRAFT、release→RELEASED、ECN 发布后旧版→OBSOLETE。
 */

/** BOM 头状态（bom_header.status：DRAFT/RELEASED/OBSOLETE） */
export const BOM_STATUS = 'DRAFT:草稿,RELEASED:已发布,OBSOLETE:已作废'

/** BOM 形态（E-17 bom_form：A 标准/B 参数化/C 工程） */
export const BOM_FORM = 'A:标准,B:参数化,C:工程'

/** BOM 视图（E-18 bom_view：EBOM/MBOM/SBOM） */
export const BOM_VIEW = 'EBOM:设计,MBOM:制造,SBOM:服务'
