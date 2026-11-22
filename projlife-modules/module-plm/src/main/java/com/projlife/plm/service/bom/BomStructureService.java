package com.projlife.plm.service.bom;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.projlife.common.api.PageReq;
import com.projlife.common.api.PageResp;
import com.projlife.common.exception.BizException;
import com.projlife.common.exception.ErrorCode;
import com.projlife.mdm.entity.MdMaterial;
import com.projlife.mdm.mapper.MdMaterialMapper;
import com.projlife.org.service.code.CodeSequenceService;
import com.projlife.org.service.code.CodeTypes;
import com.projlife.plm.entity.BomHeader;
import com.projlife.plm.entity.BomLine;
import com.projlife.plm.mapper.BomHeaderMapper;
import com.projlife.plm.mapper.BomLineMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * BOM 结构域（C3 拆分·基础层）：建档/行增删/派生转换/差异比对/参数化展开。
 * 被 BomValidateService、BomReplaceService 复用 mustGet/linesOf/create/copyLine（基础层无下游依赖）。
 * 审计注解统一保留在外观类 com.projlife.plm.service.BomService，保持内部互调不产生审计记录的既有行为。
 * BOM 二维矩阵（06 册 §2/§5：三形态 × 三视图）。
 * BR-PLM-01 唯一现行；BR-PLM-03 发布后不可编辑；BR-PLM-07 C 类 MBOM 显式不适用。
 */
@Service
public class BomStructureService {

    /** E-20 受控 8 种单位 */
    private static final Set<String> ALLOWED_UNITS = Set.of("PCS", "SET", "UNIT", "M", "KG", "PKG", "PAIR", "BOX");

    private final BomHeaderMapper headerMapper;
    private final BomLineMapper lineMapper;
    private final MdMaterialMapper materialMapper;
    private final CodeSequenceService codeSequenceService;

    public BomStructureService(BomHeaderMapper headerMapper, BomLineMapper lineMapper,
                               MdMaterialMapper materialMapper, CodeSequenceService codeSequenceService) {
        this.headerMapper = headerMapper;
        this.lineMapper = lineMapper;
        this.materialMapper = materialMapper;
        this.codeSequenceService = codeSequenceService;
    }

    public PageResp<BomHeader> page(PageReq pageReq, String form, String view, String productLine) {
        LambdaQueryWrapper<BomHeader> wrapper = new LambdaQueryWrapper<BomHeader>()
                .orderByDesc(BomHeader::getId);
        if (form != null && !form.isEmpty()) {
            wrapper.eq(BomHeader::getBomForm, form);
        }
        if (view != null && !view.isEmpty()) {
            wrapper.eq(BomHeader::getBomView, view);
        }
        if (productLine != null && !productLine.isEmpty()) {
            wrapper.eq(BomHeader::getProductLine, productLine);
        }
        Page<BomHeader> page = headerMapper.selectPage(new Page<>(pageReq.getPageNum(), pageReq.getPageSize()), wrapper);
        PageResp<BomHeader> resp = new PageResp<>();
        resp.setTotal(page.getTotal());
        resp.setPages(page.getPages());
        resp.setRecords(page.getRecords());
        return resp;
    }

    public BomHeader detail(Long id) {
        return mustGet(id);
    }

    public List<BomLine> linesOf(Long id) {
        return lineMapper.selectList(new LambdaQueryWrapper<BomLine>()
                .eq(BomLine::getBomHeaderId, id)
                .orderByAsc(BomLine::getLineNo));
    }

    /** FR-PLM-11/27：新建——C 类 + MBOM 显式不适用（422），九宫格合法性 */
    @Transactional
    public Long create(BomHeader header) {
        if (!"A".equals(header.getBomForm()) && !"B".equals(header.getBomForm()) && !"C".equals(header.getBomForm())) {
            throw BizException.badRequest("形态必须 A/B/C（E-17）");
        }
        if (!"EBOM".equals(header.getBomView()) && !"MBOM".equals(header.getBomView()) && !"SBOM".equals(header.getBomView())) {
            throw BizException.badRequest("视图必须 EBOM/MBOM/SBOM（E-18）");
        }
        if ("C".equals(header.getBomForm()) && "MBOM".equals(header.getBomView())) {
            throw BizException.of(ErrorCode.BLOCKED, "C 类工程物料无制造过程，不建 MBOM")
                    .with("blockCode", "SYS-BOM-NOT-APPLICABLE")
                    .with("suggestion", "C 类 MBOM 页签显示「不适用（工程物料无制造过程）」，BR-PLM-07");
        }
        if ("C".equals(header.getBomForm()) && header.getMdProjectId() == null) {
            throw BizException.badRequest("C 类 BOM 必选项目（FR-PLM-11）");
        }
        if (header.getProductLine() == null || header.getProductModel() == null) {
            throw BizException.badRequest("产品线与型号必填");
        }
        header.setBomNo(nextBomNo(header));
        header.setVersion("V1.0");
        header.setStatus("DRAFT");
        if ("C".equals(header.getBomForm()) && "MBOM".equals(header.getBomView())) {
            header.setMbomNotApplicable(1);
        }
        headerMapper.insert(header);
        return header.getId();
    }

    private String nextBomNo(BomHeader header) {
        String objectKey = "C".equals(header.getBomForm()) && header.getMdProjectId() != null
                ? "P" + header.getMdProjectId() : header.getProductModel();
        String display = "BOM-" + header.getBomForm() + header.getBomView() + "-" + objectKey + "-";
        return codeSequenceService.next(new CodeTypes.CodeRequest(
                "BOM:" + header.getBomForm() + ":" + header.getBomView() + ":" + objectKey, display, 2));
    }

    /** FR-PLM-12/13/14/15：加行——物料必选（禁空禁序号）、数量>0、单位受控 */
    @Transactional
    public Long addLine(BomLine line) {
        BomHeader header = mustGet(line.getBomHeaderId());
        if ("RELEASED".equals(header.getStatus()) || "OBSOLETE".equals(header.getStatus())) {
            throw BizException.badRequest("BOM 已发布不可编辑，修改必须新版本 + ECN（BR-PLM-03）");
        }
        if (line.getMaterialId() == null) {
            throw BizException.badRequest("物料必选，禁止空编码（FR-PLM-13）");
        }
        MdMaterial material = materialMapper.selectById(line.getMaterialId());
        if (material == null) {
            throw BizException.badRequest("物料主数据不存在，不得保存（BR-PLM-04）");
        }
        if (line.getQtyPerUnit() == null || line.getQtyPerUnit().signum() <= 0) {
            throw BizException.badRequest("数量必须 >0（FR-PLM-14）");
        }
        if (line.getUnit() == null || !ALLOWED_UNITS.contains(line.getUnit())) {
            throw BizException.badRequest("计量单位必须是 E-20 受控 8 种（FR-PLM-15）");
        }
        if (line.getLineNo() == null || !line.getLineNo().matches("^\\d+(-\\d+){0,2}$")) {
            throw BizException.badRequest("层级序号不规范（形如 1 / 1-1 / 1-1-1，FR-PLM-12）");
        }
        line.setMaterialCode(material.getMaterialCode());
        lineMapper.insert(line);
        return line.getId();
    }

    /** BR-PLM-06：删行软删，保留在差异比对中 */
    @Transactional
    public void removeLine(Long lineId) {
        BomLine line = lineMapper.selectById(lineId);
        if (line == null) {
            throw BizException.notFound("BOM 行不存在");
        }
        BomHeader header = mustGet(line.getBomHeaderId());
        if ("RELEASED".equals(header.getStatus()) || "OBSOLETE".equals(header.getStatus())) {
            throw BizException.badRequest("BOM 已发布不可编辑（BR-PLM-03）");
        }
        lineMapper.deleteById(lineId);
    }

    /** FR-PLM-18：项目 BOM 派生（复制行，只允许改量/删行/加项目专用行） */
    @Transactional
    public Long derive(Long goldenBomId, Long mdProjectId) {
        BomHeader golden = mustGet(goldenBomId);
        BomHeader derived = new BomHeader();
        derived.setBomForm(golden.getBomForm());
        derived.setBomView(golden.getBomView());
        derived.setProductLine(golden.getProductLine());
        derived.setProductModel(golden.getProductModel());
        derived.setMdProjectId(mdProjectId);
        derived.setBaseBomId(golden.getBaseBomId() == null ? goldenBomId : golden.getBaseBomId());
        derived.setDerivedFrom(goldenBomId);
        Long id = create(derived);
        for (BomLine line : linesOf(goldenBomId)) {
            BomLine copy = new BomLine();
            copy.setBomHeaderId(id);
            copy.setLineNo(line.getLineNo());
            copy.setMaterialId(line.getMaterialId());
            copy.setMaterialCode(line.getMaterialCode());
            copy.setQtyPerUnit(line.getQtyPerUnit());
            copy.setUnit(line.getUnit());
            copy.setLossRate(line.getLossRate());
            copy.setMaterialCategory(line.getMaterialCategory());
            copy.setPointCode(line.getPointCode());
            copy.setIsProjectSpecial(line.getIsProjectSpecial());
            copy.setSourceType(line.getSourceType());
            lineMapper.insert(copy);
        }
        return id;
    }

    /** FR-PLM-21 视图转换（06 册 §2.4）：EBOM→MBOM 加工艺辅料行；EBOM→SBOM 过滤（A-17：is_controlled 口径） */
    @Transactional
    public Long convert(Long sourceBomId, String targetView) {
        BomHeader source = mustGet(sourceBomId);
        if (!"EBOM".equals(source.getBomView())) {
            throw BizException.badRequest("仅支持 EBOM→MBOM / EBOM→SBOM（06 册 §2.4）");
        }
        if ("MBOM".equals(targetView) && "C".equals(source.getBomForm())) {
            throw BizException.of(ErrorCode.BLOCKED, "C 类工程物料无制造过程，不建 MBOM")
                    .with("blockCode", "SYS-BOM-NOT-APPLICABLE");
        }
        BomHeader target = new BomHeader();
        target.setBomForm(source.getBomForm());
        target.setBomView(targetView);
        target.setProductLine(source.getProductLine());
        target.setProductModel(source.getProductModel());
        target.setMdProjectId(source.getMdProjectId());
        target.setSourceBomId(sourceBomId);
        Long id = create(target);

        if ("MBOM".equals(targetView)) {
            for (BomLine line : linesOf(sourceBomId)) {
                BomLine copy = copyLine(id, line);
                // ④ 设置来源：按物料类别口径（S3 简化：外购件→PURCHASE，标准件→STD，其余 SELF）
                MdMaterial material = materialMapper.selectById(line.getMaterialId());
                if (material != null) {
                    String type = "STD".equals(material.getCategory()) ? "STD"
                            : "PURCHASE".equals(material.getCategory()) ? "PURCHASE" : "SELF";
                    copy.setSourceType(type);
                }
                lineMapper.insert(copy);
            }
            // ② 工艺辅料行（端子/扎带/标签，虚拟件编码 V- 通过主数据；此处用物料库中 V- 码，无则跳过）
            addAuxLine(id, "V-AUX-TERM", "1-90", "PCS");
            addAuxLine(id, "V-AUX-TIE", "1-91", "PCS");
            addAuxLine(id, "V-AUX-LABEL", "1-92", "PCS");
        } else if ("SBOM".equals(targetView)) {
            for (BomLine line : linesOf(sourceBomId)) {
                MdMaterial material = materialMapper.selectById(line.getMaterialId());
                // A-17：SBOM 只保留受控件（安全件/关键件=可更换件口径）
                if (material != null && material.getIsControlled() != null && material.getIsControlled() == 1) {
                    lineMapper.insert(copyLine(id, line));
                }
            }
        }
        return id;
    }

    private void addAuxLine(Long bomId, String auxCode, String lineNo, String unit) {
        MdMaterial aux = materialMapper.selectOne(new LambdaQueryWrapper<MdMaterial>()
                .eq(MdMaterial::getMaterialCode, auxCode).last("LIMIT 1"));
        if (aux == null) {
            return;
        }
        BomLine auxLine = new BomLine();
        auxLine.setBomHeaderId(bomId);
        auxLine.setLineNo(lineNo);
        auxLine.setMaterialId(aux.getId());
        auxLine.setMaterialCode(aux.getMaterialCode());
        auxLine.setQtyPerUnit(new BigDecimal("1"));
        auxLine.setUnit(unit);
        auxLine.setIsProjectSpecial(0);
        lineMapper.insert(auxLine);
    }

    /** 行复制模板：convert/expand（本类）与 publishEcn（BomReplaceService）共用 */
    BomLine copyLine(Long targetBomId, BomLine source) {
        BomLine copy = new BomLine();
        copy.setBomHeaderId(targetBomId);
        copy.setLineNo(source.getLineNo());
        copy.setMaterialId(source.getMaterialId());
        copy.setMaterialCode(source.getMaterialCode());
        copy.setQtyPerUnit(source.getQtyPerUnit());
        copy.setUnit(source.getUnit());
        copy.setLossRate(source.getLossRate());
        copy.setMaterialCategory(source.getMaterialCategory());
        copy.setPointCode(source.getPointCode());
        copy.setIsProjectSpecial(source.getIsProjectSpecial());
        copy.setSourceType(source.getSourceType());
        return copy;
    }

    /** FR-PLM-20：两份 BOM 差异（新增/删除/改量/换料） */
    public Map<String, Object> diff(Long bomAId, Long bomBId) {
        Map<String, BomLine> linesA = new HashMap<>();
        for (BomLine line : linesOf(bomAId)) {
            linesA.put(line.getMaterialId() + "@" + line.getLineNo(), line);
        }
        Map<String, BomLine> linesB = new HashMap<>();
        for (BomLine line : linesOf(bomBId)) {
            linesB.put(line.getMaterialId() + "@" + line.getLineNo(), line);
        }
        List<Map<String, Object>> added = new ArrayList<>();
        List<Map<String, Object>> removed = new ArrayList<>();
        List<Map<String, Object>> changed = new ArrayList<>();
        for (Map.Entry<String, BomLine> entry : linesB.entrySet()) {
            BomLine a = linesA.get(entry.getKey());
            if (a == null) {
                added.add(rowOf(entry.getValue(), "ADDED"));
            } else if (a.getQtyPerUnit().compareTo(entry.getValue().getQtyPerUnit()) != 0) {
                Map<String, Object> row = rowOf(entry.getValue(), "QTY_CHANGED");
                row.put("qtyA", a.getQtyPerUnit());
                row.put("qtyB", entry.getValue().getQtyPerUnit());
                changed.add(row);
            }
        }
        for (Map.Entry<String, BomLine> entry : linesA.entrySet()) {
            if (!linesB.containsKey(entry.getKey())) {
                removed.add(rowOf(entry.getValue(), "REMOVED"));
            }
        }
        Map<String, Object> result = new HashMap<>();
        result.put("added", added);
        result.put("removed", removed);
        result.put("qtyChanged", changed);
        return result;
    }

    private Map<String, Object> rowOf(BomLine line, String diffType) {
        Map<String, Object> row = new HashMap<>();
        row.put("diffType", diffType);
        row.put("lineNo", line.getLineNo());
        row.put("materialCode", line.getMaterialCode());
        row.put("qtyPerUnit", line.getQtyPerUnit());
        row.put("unit", line.getUnit());
        return row;
    }

    /** FR-PLM-22：B 类参数化展开（节数 = 塔高/段长 向上取整 × 标准节行数量） */
    @Transactional
    public Long expand(Long templateBomId, Map<String, Object> params, Long mdProjectId) {
        BomHeader template = mustGet(templateBomId);
        if (!"B".equals(template.getBomForm())) {
            throw BizException.badRequest("仅 B 类参数化产品支持展开（FR-PLM-22）");
        }
        double towerHeight = Double.parseDouble(String.valueOf(params.getOrDefault("towerHeight", "0")));
        double sectionLength = Double.parseDouble(String.valueOf(params.getOrDefault("sectionLength", "1")));
        if (towerHeight <= 0 || sectionLength <= 0) {
            throw BizException.badRequest("塔高与段长必填且 >0");
        }
        int sections = (int) Math.ceil(towerHeight / sectionLength);

        BomHeader project = new BomHeader();
        project.setBomForm("B");
        project.setBomView(template.getBomView());
        project.setProductLine(template.getProductLine());
        project.setProductModel(template.getProductModel());
        project.setMdProjectId(mdProjectId);
        project.setDerivedFrom(templateBomId);
        project.setParamJson("{\"towerHeight\":" + towerHeight + ",\"sectionLength\":" + sectionLength
                + ",\"sections\":" + sections + "}");
        Long id = create(project);
        for (BomLine line : linesOf(templateBomId)) {
            BomLine expanded = copyLine(id, line);
            if (line.getRemark() != null && line.getRemark().contains("SECTION")) {
                expanded.setQtyPerUnit(line.getQtyPerUnit().multiply(BigDecimal.valueOf(sections)));
                expanded.setRemark(line.getRemark() + " x" + sections);
            }
            lineMapper.insert(expanded);
        }
        return id;
    }

    /**
     * 子域协作入口：按 id 取 BOM 头，不存在抛 notFound（Validate/Replace 复用）。
     */
    BomHeader mustGet(Long id) {
        BomHeader header = headerMapper.selectById(id);
        if (header == null) {
            throw BizException.notFound("BOM 不存在");
        }
        return header;
    }
}
