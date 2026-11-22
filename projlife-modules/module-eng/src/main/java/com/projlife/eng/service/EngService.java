package com.projlife.eng.service;

import com.projlife.common.api.PageReq;
import com.projlife.common.api.PageResp;
import com.projlife.eng.entity.EngCrew;
import com.projlife.eng.entity.EngDispatch;
import com.projlife.eng.entity.EngRectification;
import com.projlife.eng.entity.EngUnit;
import com.projlife.eng.entity.EngWorker;
import com.projlife.eng.service.eng.EngDispatchService;
import com.projlife.eng.service.eng.EngRectificationService;
import com.projlife.eng.service.eng.EngUnitService;
import com.projlife.eng.service.eng.EngWorkerService;
import com.projlife.org.service.audit.Audited;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 工程交付外观服务（V4-05 M10，C3 拆分）：班组/人员准入、派工（BR-03/04）、机组状态机 E-29、
 * 整改闭环（UC-ENG-08）、售后（BR-ENG-08）。对外契约零变化，18 个 public 方法签名零变化，
 * 内部委托四个子域（com.projlife.eng.service.eng 包），EngController 18 处调用点零改动。
 * <ul>
 *   <li>{@link EngWorkerService} 人员班组建档准入域：FR-ENG-01/02 人员档案（W 编号）与激活
 *       （UC-ENG-10 保险校验）/班组选择器（SPRINT-A 派工联动数据源）/人员台账</li>
 *   <li>{@link EngDispatchService} 派工域：FR-ENG-03 派工单（BR-03/04）+ E-32 五态机
 *       （SEC-R26 CAS 守卫）+ 派工台账</li>
 *   <li>{@link EngUnitService} 机组域：FR-ENG-21 一机一档（U-P{项目}-{3位}）+ E-29 状态机
 *       （SEC-R26 CAS，验收落 24 个月质保）+ 机组台账（机组建档随 EngUnit 聚合归机组域而非建档域）</li>
 *   <li>{@link EngRectificationService} 整改闭环域：FR-ENG-14 三来源整改五态闭环（UC-ENG-08）
 *       + FR-ENG-08 整体验收前置 + 整改台账</li>
 * </ul>
 * 依赖分层无环：四个子域各自仅依赖本域 mapper 与共享基础设施（MdmApi/CodeSequenceService），
 * 相互之间零调用边——不同于 Bom/Bid 拆分需指定基座域，此处无环平凡成立（真拆四域未降级）。
 * @Audited 统一保留在本外观层（审计切面 @Around 基于 Spring 代理：仅 Controller 外部调用触发一次，
 * 子域内不再互调外域、无重复审计，与拆分前行为逐一对齐）；@Transactional 外观与子域写方法双层
 * REQUIRED join 单一物理事务（读方法两侧均无事务注解，与拆分前一致）。
 * 权限校验拆分前后均在 EngController @RequirePermission 层（本类从无 @RequirePermission，无迁移项）。
 * 方法体逐行原样迁移：本拆分不存在跨域调用边（activateWorker→assertWorkerAuthorizable 同域类内
 * 直调、mustGetDispatch 仅派工域四方法使用留 private），无需跨域加前缀/提升包私有/留副本。
 */
@Service
public class EngService {

    private final EngWorkerService workerService;
    private final EngDispatchService dispatchService;
    private final EngUnitService unitService;
    private final EngRectificationService rectificationService;

    public EngService(EngWorkerService workerService, EngDispatchService dispatchService,
                      EngUnitService unitService, EngRectificationService rectificationService) {
        this.workerService = workerService;
        this.dispatchService = dispatchService;
        this.unitService = unitService;
        this.rectificationService = rectificationService;
    }

    // ---------- 班组（SPRINT-A 派工联动选择器数据源） ----------

    public List<EngCrew> crews() {
        return workerService.crews();
    }

    // ---------- 人员准入（FR-ENG-01/02，UC-ENG-10） ----------

    /** FR-ENG-02：授权前置——保险过期拒绝（UC-ENG-10）。PENDING 可激活，FROZEN/EXPIRED 不可。 */
    public void assertWorkerAuthorizable(Long workerId) {
        workerService.assertWorkerAuthorizable(workerId);
    }

    /** FR-ENG-01/02：建人员档案（身份证 AES 密文占位）+ 激活（UC-ENG-10 保险校验） */
    @Audited(module = "eng", action = "create_worker", targetType = "eng_worker", targetId = "{0.workerCode}")
    @Transactional
    public Long assertWorkerAndCreate(EngWorker worker) {
        return workerService.assertWorkerAndCreate(worker);
    }

    @Audited(module = "eng", action = "activate_worker", targetType = "eng_worker", targetId = "{0}")
    @Transactional
    public void activateWorker(Long workerId) {
        workerService.activateWorker(workerId);
    }

    // ---------- 派工（FR-ENG-03，BR-03/04） ----------

    public PageResp<EngDispatch> dispatchPage(PageReq pageReq, String status) {
        return dispatchService.dispatchPage(pageReq, status);
    }

    // ---------- 台账列表（SPRINT-UID-R20：人员/机组/整改此前仅有写入端点无列表） ----------

    /** 人员台账（FR-ENG-01/02 准入状态可视） */
    public PageResp<EngWorker> workers(PageReq pageReq, String status, Long crewId) {
        return workerService.workers(pageReq, status, crewId);
    }

    /** 机组台账（FR-ENG-21 一机一档；按项目过滤） */
    public PageResp<EngUnit> units(PageReq pageReq, Long projectId, String status) {
        return unitService.units(pageReq, projectId, status);
    }

    /** 整改台账（FR-ENG-14 闭环可视；按项目过滤） */
    public PageResp<EngRectification> rectifications(PageReq pageReq, Long projectId, String status) {
        return rectificationService.rectifications(pageReq, projectId, status);
    }

    /** FR-ENG-03：派工单（BR-03 必挂项目；BR-04 必选风场） */
    @Audited(module = "eng", action = "create_dispatch", targetType = "eng_dispatch", targetId = "{0.dispatchNo}")
    @Transactional
    public Long createDispatch(EngDispatch dispatch) {
        return dispatchService.createDispatch(dispatch);
    }

    /** E-32：TO_DISPATCH → DISPATCHED（下发） */
    @Audited(module = "eng", action = "dispatch_send", targetType = "eng_dispatch", targetId = "{0}")
    @Transactional
    public void sendDispatch(Long dispatchId) {
        dispatchService.sendDispatch(dispatchId);
    }

    /** E-32：DISPATCHED → DOING（开工） */
    @Transactional
    public void startDispatch(Long dispatchId) {
        dispatchService.startDispatch(dispatchId);
    }

    /** E-32：DOING → TO_ACCEPT → DONE */
    @Transactional
    public void acceptDispatch(Long dispatchId) {
        dispatchService.acceptDispatch(dispatchId);
    }

    @Transactional
    public void closeDispatch(Long dispatchId) {
        dispatchService.closeDispatch(dispatchId);
    }

    // ---------- 机组（FR-ENG-21 一机一档，E-29） ----------

    /** FR-ENG-21：机组建档（U-{project_code}-{3位}） */
    @Audited(module = "eng", action = "create_unit", targetType = "eng_unit", targetId = "{0.unitNo}")
    @Transactional
    public Long createUnit(EngUnit unit) {
        return unitService.createUnit(unit);
    }

    /** E-29：TO_INSTALL → INSTALLING → TO_DEBUG → ACCEPTED（安装/调试/验收推进） */
    @Audited(module = "eng", action = "advance_unit", targetType = "eng_unit", targetId = "{0}")
    @Transactional
    public void advanceUnit(Long unitId, String targetStatus) {
        unitService.advanceUnit(unitId, targetStatus);
    }

    // ---------- 整改闭环（FR-ENG-14，UC-ENG-08） ----------

    /** 三来源整改（AI/MANUAL/SUPERVISOR） */
    @Audited(module = "eng", action = "create_rectification", targetType = "eng_rectification", targetId = "{0.rectNo}")
    @Transactional
    public Long createRectification(EngRectification rect) {
        return rectificationService.createRectification(rect);
    }

    /** 整改状态机：PENDING → DOING → TO_REVIEW → PASSED → CLOSED（不通过回 DOING） */
    @Transactional
    public void advanceRectification(Long rectId, String targetStatus, String rejectReason) {
        rectificationService.advanceRectification(rectId, targetStatus, rejectReason);
    }

    /** FR-ENG-08：整体验收前置——无未闭环整改 */
    public void assertNoOpenRectification(Long projectId) {
        rectificationService.assertNoOpenRectification(projectId);
    }
}
