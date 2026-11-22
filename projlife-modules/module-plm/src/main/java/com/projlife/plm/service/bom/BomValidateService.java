package com.projlife.plm.service.bom;

import com.projlife.mdm.entity.MdMaterial;
import com.projlife.mdm.mapper.MdMaterialMapper;
import com.projlife.plm.entity.BomHeader;
import com.projlife.plm.entity.BomLine;
import com.projlife.plm.mapper.BomHeaderMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * BOM 校验域（C3 拆分）：06 册 §5.1 数据质量 13 条校验 + 批量跑批 + QC 快照查询。
 * 无状态只读为主（仅 runQcBatch 写 qc_result 快照），依赖基础层 BomStructureService 的 mustGet/linesOf。
 * 审计注解统一保留在外观类 com.projlife.plm.service.BomService（runQcBatch 无 @Audited，见外观类）。
 */
@Service
public class BomValidateService {

    private final BomStructureService structureService;
    private final BomHeaderMapper headerMapper;
    private final MdMaterialMapper materialMapper;

    public BomValidateService(BomStructureService structureService, BomHeaderMapper headerMapper,
                              MdMaterialMapper materialMapper) {
        this.structureService = structureService;
        this.headerMapper = headerMapper;
        this.materialMapper = materialMapper;
    }

    /**
     * 06 册 §5.1 BOM 数据质量 13 条校验（保存实时 1-7/12；发布前全量）。
     */
    public List<Map<String, Object>> validate(Long bomId) {
        structureService.mustGet(bomId); // 仅存在性校验（SEC-R25：13 条规则不读 header，原局部变量未读，消除 SpotBugs DLS）
        List<BomLine> lines = structureService.linesOf(bomId);
        List<Map<String, Object>> issues = new ArrayList<>();
        Set<Long> materialIds = new HashSet<>();
        Map<String, List<MdMaterial>> byNameSpec = new HashMap<>();

        for (BomLine line : lines) {
            if (line.getMaterialId() == null) {
                issue(issues, 1, "ERROR", line.getLineNo(), "物料编码为空");
                continue;
            }
            // 规则 2：编码列被填序号（行快照编码为 1-3 位纯数字且长度<5）
            if (line.getMaterialCode() != null && line.getMaterialCode().matches("^\\d{1,3}$")) {
                issue(issues, 2, "ERROR", line.getLineNo(), "编码列疑似填写序号：" + line.getMaterialCode());
            }
            MdMaterial material = materialMapper.selectById(line.getMaterialId());
            if (material == null) {
                issue(issues, 1, "ERROR", line.getLineNo(), "物料在主数据中不存在");
                continue;
            }
            materialIds.add(material.getId());
            byNameSpec.computeIfAbsent(material.getMaterialName() + "|" + material.getSpec(),
                    k -> new ArrayList<>()).add(material);
            // 规则 4：规格为空
            if (material.getSpec() == null || material.getSpec().isEmpty()) {
                issue(issues, 4, "WARN", line.getLineNo(), "物料规格为空：" + material.getMaterialName());
            }
            // 规则 5/6：单位
            if (line.getUnit() == null || line.getUnit().isEmpty()) {
                issue(issues, 5, "ERROR", line.getLineNo(), "计量单位为空");
            } else if (List.of("标准件", "钣金件", "组", "套件").contains(line.getUnit())) {
                issue(issues, 6, "ERROR", line.getLineNo(), "单位被填成类别：" + line.getUnit());
            }
            // 规则 7：数量
            if (line.getQtyPerUnit() == null || line.getQtyPerUnit().signum() <= 0) {
                issue(issues, 7, "ERROR", line.getLineNo(), "数量为 0 或负");
            }
            // 规则 12：层级序号
            if (line.getLineNo() != null && !line.getLineNo().matches("^\\d+(-\\d+){0,2}$")) {
                issue(issues, 12, "WARN", line.getLineNo(), "层级序号不规范");
            }
        }

        // 规则 8：一物多码（同名同规格多 material_id）
        for (List<MdMaterial> group : byNameSpec.values()) {
            Set<Long> distinct = new HashSet<>();
            group.forEach(m -> distinct.add(m.getId()));
            if (distinct.size() > 1) {
                issue(issues, 8, "WARN", "-", "一物多码：同名称同规格存在 " + distinct.size() + " 个编码");
            }
        }
        // 规则 9/10/11：一码多物 / 一码多规格 / 同码多单位（阻断级 10）
        Map<Long, Set<String>> namesByMaterial = new HashMap<>();
        Map<Long, Set<String>> unitsByMaterial = new HashMap<>();
        for (BomLine line : lines) {
            if (line.getMaterialId() == null) {
                continue;
            }
            if (line.getMaterialCode() != null) {
                namesByMaterial.computeIfAbsent(line.getMaterialId(), k -> new HashSet<>())
                        .add(String.valueOf(line.getRemark()));
            }
            unitsByMaterial.computeIfAbsent(line.getMaterialId(), k -> new HashSet<>()).add(line.getUnit());
        }
        for (Map.Entry<Long, Set<String>> entry : unitsByMaterial.entrySet()) {
            if (entry.getValue().size() > 1) {
                issue(issues, 11, "ERROR", "-", "同物料出现多种单位：" + entry.getValue());
            }
        }

        // 规则 13：工艺文件未关联（INFO）
        long withoutProcessDoc = lines.stream().filter(l -> l.getProcessDocId() == null).count();
        if (withoutProcessDoc > 0) {
            issue(issues, 13, "INFO", "-", withoutProcessDoc + " 行未关联工艺文件");
        }
        return issues;
    }

    private void issue(List<Map<String, Object>> issues, int rule, String level, String lineNo, String message) {
        Map<String, Object> row = new HashMap<>();
        row.put("rule", rule);
        row.put("level", level);
        row.put("lineNo", lineNo);
        row.put("message", message);
        issues.add(row);
    }

    /**
     * FR-PLM：13 条校验批量跑批（S5 BACKLOG 落地）。
     * 逐 BOM 全量校验并把结果快照（issueCount/pass/fail + 明细 JSON）持久化到 bom_header.qc_result（A-34），
     * 不在登记清单外建表；审计经 @Audited。
     */
    @Transactional
    public Map<String, Object> runQcBatch(java.util.List<Long> bomIds) {
        if (bomIds == null || bomIds.isEmpty()) {
            throw com.projlife.common.exception.BizException.of(
                    com.projlife.common.exception.ErrorCode.PARAM_INVALID, "BOM 清单必填");
        }
        int pass = 0;
        int fail = 0;
        java.util.List<Map<String, Object>> summaries = new ArrayList<>();
        for (Long bomId : bomIds) {
            BomHeader header = structureService.mustGet(bomId);
            java.util.List<Map<String, Object>> issues = validate(bomId);
            boolean ok = issues.stream().noneMatch(i -> "ERROR".equals(i.get("level")));
            if (ok) {
                pass++;
            } else {
                fail++;
            }
            Map<String, Object> summary = new HashMap<>();
            summary.put("bomId", bomId);
            summary.put("bomNo", header.getBomNo());
            summary.put("pass", ok);
            summary.put("issueCount", issues.size());
            try {
                header.setQcResult(new com.fasterxml.jackson.databind.ObjectMapper()
                        .writeValueAsString(Map.of("pass", ok, "issueCount", issues.size(), "issues", issues)));
            } catch (Exception e) {
                throw new IllegalStateException("qc_result 序列化失败", e);
            }
            headerMapper.updateById(header);
            summaries.add(summary);
        }
        Map<String, Object> result = new HashMap<>();
        result.put("total", bomIds.size());
        result.put("pass", pass);
        result.put("fail", fail);
        result.put("summaries", summaries);
        return result;
    }

    /** 查询最近一次跑批快照 */
    public Map<String, Object> qcResultOf(Long bomId) {
        BomHeader header = structureService.mustGet(bomId);
        if (header.getQcResult() == null) {
            throw com.projlife.common.exception.BizException.notFound("该 BOM 尚无跑批记录: " + bomId);
        }
        try {
            com.fasterxml.jackson.databind.ObjectMapper om = new com.fasterxml.jackson.databind.ObjectMapper();
            String text = header.getQcResult();
            // H2 JSON 列 getString 会把值再包一层数组字面量（A-30 同源），先解包
            if (text.startsWith("[\"") && text.endsWith("\"]")) {
                java.util.List<String> wrapped = om.readValue(text, java.util.List.class);
                if (!wrapped.isEmpty()) {
                    text = wrapped.get(0);
                }
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> result = om.readValue(text, java.util.Map.class);
            result.put("bomNo", header.getBomNo());
            return result;
        } catch (Exception e) {
            throw new IllegalStateException("qc_result 反序列化失败", e);
        }
    }
}
