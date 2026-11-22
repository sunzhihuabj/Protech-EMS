package com.projlife.mes.service.mes;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.projlife.common.context.UserContextHolder;
import com.projlife.common.exception.BizException;
import com.projlife.mes.entity.MesAndon;
import com.projlife.mes.mapper.MesAndonMapper;
import com.projlife.org.service.code.CodeSequenceService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Andon 报警域（C3 拆分基础层）：FR-MES-28 一键报警（CodeTypes.andon 编码引擎取号）/
 * FR-MES-30 分级升级（job 每分钟入口：5/15/30 分钟未响应 → 2/3 级，SEC-R26 CAS 等级条件更新防并发双升级）/
 * 响应与解决闭环（R-A2 B-P1-13，OPEN→RESPONDED→RESOLVED）。
 * 最独立域（仅依赖 andonMapper + 编码服务，无 service 级出边）优先抽出为基础层；
 * 工序域 qcRelease→raiseAndon 向下依赖本域，分层无环。
 * 审计注解（@Audited）统一保留在外观类 com.projlife.mes.service.MesService
 * （切面基于 Spring 代理：仅外部调用触发一次；工序域内部委托触发 raiseAndon 不新增审计记录，
 * 与拆分前"类内自调用绕过代理"行为逐一对齐，审计触发行为零变化）。
 * @Transactional 子域写方法 REQUIRED join 外观层事务，单一物理事务。
 */
@Service
public class MesAndonService {

    private final MesAndonMapper andonMapper;
    private final CodeSequenceService codeSequenceService;

    public MesAndonService(MesAndonMapper andonMapper, CodeSequenceService codeSequenceService) {
        this.andonMapper = andonMapper;
        this.codeSequenceService = codeSequenceService;
    }

    /** FR-MES-28：Andon 一键报警 */
    @Transactional
    public MesAndon raiseAndon(Long productionOrderId, Long processOrderId, String alertType, String content) {
        MesAndon andon = new MesAndon();
        // SEC-R28 合并：两侧同修（R-A2/SEC-R26），取 CodeTypes.andon 工厂写法（禁手拼 CodeRequest）
        andon.setAndonNo(codeSequenceService.next(com.projlife.org.service.code.CodeTypes.andon(
                LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd")))));
        andon.setProductionOrderId(productionOrderId);
        andon.setProcessOrderId(processOrderId);
        andon.setAlertType(alertType);
        andon.setAlertLevel(1);
        andon.setContent(content);
        andon.setStatus("OPEN");
        andonMapper.insert(andon);
        return andon;
    }

    /** FR-MES-30：Andon 分级升级（job 每分钟入口：5/15/30 分钟未响应 → 2/3 级） */
    @Transactional
    public int escalateAndons() {
        List<MesAndon> open = andonMapper.selectList(new LambdaQueryWrapper<MesAndon>()
                .eq(MesAndon::getStatus, "OPEN")
                .lt(MesAndon::getAlertLevel, 3));
        int escalated = 0;
        LocalDateTime now = LocalDateTime.now();
        for (MesAndon andon : open) {
            long minutes = java.time.Duration.between(andon.getAndonNo() == null ? now : createdAtOf(andon), now).toMinutes();
            int targetLevel = minutes >= 30 ? 3 : minutes >= 15 ? 2 : 0;
            if (targetLevel > andon.getAlertLevel()) {
                // SEC-R26：CAS——等级条件更新防并发 job 双升级（防重复置锁/重复通知）
                int rows = andonMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<MesAndon>()
                        .eq(MesAndon::getId, andon.getId())
                        .lt(MesAndon::getAlertLevel, targetLevel)
                        .set(MesAndon::getAlertLevel, targetLevel)
                        .set(MesAndon::getEscalateAt, now));
                if (rows > 0) {
                    escalated++;
                }
            }
        }
        return escalated;
    }

    private LocalDateTime createdAtOf(MesAndon andon) {
        return andon.getCreatedAt() == null ? LocalDateTime.now() : andon.getCreatedAt();
    }

    /** 审计 R-A2 B-P1-13：Andon 响应（OPEN→RESPONDED；升级链闭环前置） */
    @Transactional
    public int respondAndon(Long andonId, Long handlerId) {
        MesAndon andon = andonMapper.selectById(andonId);
        if (andon == null) {
            throw BizException.notFound("Andon 报警不存在: " + andonId);
        }
        if (!"OPEN".equals(andon.getStatus())) {
            throw BizException.badRequest("仅 OPEN 报警可响应（当前 " + andon.getStatus() + "）");
        }
        andon.setStatus("RESPONDED");
        andon.setHandlerId(handlerId == null ? UserContextHolder.currentUserId() : handlerId);
        andon.setResponseAt(LocalDateTime.now());
        return andonMapper.updateById(andon);
    }

    /** 审计 R-A2 B-P1-13：Andon 解决（RESPONDED→RESOLVED，闭环） */
    @Transactional
    public int resolveAndon(Long andonId, String solution) {
        MesAndon andon = andonMapper.selectById(andonId);
        if (andon == null) {
            throw BizException.notFound("Andon 报警不存在: " + andonId);
        }
        if (!"RESPONDED".equals(andon.getStatus())) {
            throw BizException.badRequest("仅已响应（RESPONDED）报警可解决（当前 " + andon.getStatus() + "）");
        }
        andon.setStatus("RESOLVED");
        andon.setResolveAt(LocalDateTime.now());
        andon.setContent((andon.getContent() == null ? "" : andon.getContent()) + "｜解决：" + (solution == null ? "" : solution));
        return andonMapper.updateById(andon);
    }
}
