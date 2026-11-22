package com.projlife.plm.service;

import com.projlife.common.api.PageReq;
import com.projlife.common.api.PageResp;
import com.projlife.org.service.audit.Audited;
import com.projlife.plm.entity.BomChange;
import com.projlife.plm.entity.BomHeader;
import com.projlife.plm.entity.BomLine;
import com.projlife.plm.service.bom.BomReplaceService;
import com.projlife.plm.service.bom.BomStructureService;
import com.projlife.plm.service.bom.BomValidateService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/**
 * BOM 外观服务（C3 拆分）：对外契约零变化，内部委托三个子域（com.projlife.plm.service.bom 包）。
 * <ul>
 *   <li>{@link BomStructureService} 结构域：建档/行增删/派生转换/差异比对/参数化展开（基础层）</li>
 *   <li>{@link BomValidateService} 校验域：06 册 §5.1 数据质量 13 条校验/批量跑批/QC 快照</li>
 *   <li>{@link BomReplaceService} 替换/ECN 域：发布/ECN 台账与变更/版本发布</li>
 * </ul>
 * 依赖分层无环：Structure（基础层）← Validate ← Replace。
 * @Audited 统一保留在本外观层（审计切面基于 Spring 代理）：仅 Controller 外部调用触发一次；
 * 子域之间互调（如 publishEcn→structureService.create、release→validateService.validate）不产生审计记录，
 * 与拆分前"类内自调用绕过代理、不触发 @Audited"的行为逐一对齐，审计行为零变化。
 * BOM 二维矩阵（06 册 §2/§5：三形态 × 三视图）。
 * BR-PLM-01 唯一现行；BR-PLM-03 发布后不可编辑；BR-PLM-07 C 类 MBOM 显式不适用。
 */
@Service
public class BomService {

    private final BomStructureService structureService;
    private final BomValidateService validateService;
    private final BomReplaceService replaceService;

    public BomService(BomStructureService structureService, BomValidateService validateService,
                      BomReplaceService replaceService) {
        this.structureService = structureService;
        this.validateService = validateService;
        this.replaceService = replaceService;
    }

    public PageResp<BomHeader> page(PageReq pageReq, String form, String view, String productLine) {
        return structureService.page(pageReq, form, view, productLine);
    }

    public BomHeader detail(Long id) {
        return structureService.detail(id);
    }

    public List<BomLine> linesOf(Long id) {
        return structureService.linesOf(id);
    }

    /** FR-PLM-11/27：新建——C 类 + MBOM 显式不适用（422），九宫格合法性 */
    @Audited(module = "bom", action = "create_bom", targetType = "bom_header", targetId = "{0.bomNo}")
    @Transactional
    public Long create(BomHeader header) {
        return structureService.create(header);
    }

    /** FR-PLM-12/13/14/15：加行——物料必选（禁空禁序号）、数量>0、单位受控 */
    @Audited(module = "bom", action = "add_bom_line", targetType = "bom_header", targetId = "{0.bomHeaderId}")
    @Transactional
    public Long addLine(BomLine line) {
        return structureService.addLine(line);
    }

    /** BR-PLM-06：删行软删，保留在差异比对中 */
    @Audited(module = "bom", action = "remove_bom_line", targetType = "bom_line", targetId = "{0}")
    @Transactional
    public void removeLine(Long lineId) {
        structureService.removeLine(lineId);
    }

    /**
     * 06 册 §5.1 BOM 数据质量 13 条校验（保存实时 1-7/12；发布前全量）。
     */
    public List<Map<String, Object>> validate(Long bomId) {
        return validateService.validate(bomId);
    }

    /**
     * FR-PLM：13 条校验批量跑批（S5 BACKLOG 落地）。
     * 逐 BOM 全量校验并把结果快照（issueCount/pass/fail + 明细 JSON）持久化到 bom_header.qc_result（A-34），
     * 不在登记清单外建表；审计经 @Audited。
     */
    @Transactional
    public Map<String, Object> runQcBatch(java.util.List<Long> bomIds) {
        return validateService.runQcBatch(bomIds);
    }

    /** 查询最近一次跑批快照 */
    public Map<String, Object> qcResultOf(Long bomId) {
        return validateService.qcResultOf(bomId);
    }

    /** FR-PLM-26 + BR-PLM-01：发布——全量校验无 ERROR 才可发布；原子切换现行 */
    @Audited(module = "bom", action = "release_bom", targetType = "bom_header", targetId = "{0}")
    @Transactional
    public Map<String, Object> release(Long bomId) {
        return replaceService.release(bomId);
    }

    /** FR-PLM-18：项目 BOM 派生（复制行，只允许改量/删行/加项目专用行） */
    @Audited(module = "bom", action = "derive_bom", targetType = "bom_header", targetId = "{0}")
    @Transactional
    public Long derive(Long goldenBomId, Long mdProjectId) {
        return structureService.derive(goldenBomId, mdProjectId);
    }

    /** FR-PLM-21 视图转换（06 册 §2.4）：EBOM→MBOM 加工艺辅料行；EBOM→SBOM 过滤（A-17：is_controlled 口径） */
    @Audited(module = "bom", action = "convert_bom", targetType = "bom_header", targetId = "{0}")
    @Transactional
    public Long convert(Long sourceBomId, String targetView) {
        return structureService.convert(sourceBomId, targetView);
    }

    /** FR-PLM-20：两份 BOM 差异（新增/删除/改量/换料） */
    public Map<String, Object> diff(Long bomAId, Long bomBId) {
        return structureService.diff(bomAId, bomBId);
    }

    /** FR-PLM-22：B 类参数化展开（节数 = 塔高/段长 向上取整 × 标准节行数量） */
    @Audited(module = "bom", action = "expand_bom", targetType = "bom_header", targetId = "{0}")
    @Transactional
    public Long expand(Long templateBomId, Map<String, Object> params, Long mdProjectId) {
        return structureService.expand(templateBomId, params, mdProjectId);
    }

    /** ECN 台账（审批列表数据源，SPRINT-ORPHAN1 转正） */
    public List<BomChange> ecnList(String status) {
        return replaceService.ecnList(status);
    }

    /** FR-PLM-28/30 + BR-09：ECN 变更（旧料处置必填 ≥10 字） */
    @Audited(module = "bom", action = "create_ecn", targetType = "bom_change", targetId = "{0.changeNo}")
    @Transactional
    public Long createEcn(BomChange change) {
        return replaceService.createEcn(change);
    }

    /** FR-PLM-32：批准发布——新版本置现行、旧版 OBSOLETE */
    @Audited(module = "bom", action = "publish_ecn", targetType = "bom_change", targetId = "{0}")
    @Transactional
    public Map<String, Object> publishEcn(Long changeId, boolean approved) {
        return replaceService.publishEcn(changeId, approved);
    }
}
